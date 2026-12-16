package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.detect.TextDetector;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.TailResponse;
import io.github.alablan.stoneplus.file.dto.TextKind;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.FileIoFactory;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 大日志末尾快照服务 (PROPOSAL_FILE_TAIL §9, 融合版一期).
 * <p>
 * 与 {@link FileBrowserService#preview} 的分工: preview 读「开头」
 * ({@code readPrefix}, 带 md5 CAS 基线, 是编辑的入口), 本服务读「末尾」
 * ({@code readRange}, 纯只读, <b>不算 md5</b> — 10GB 文件算 md5 = 远端全文件扫描,
 * 而快照没有保存语义). 每次请求一条 transport (同步自建连接、跑完即关),
 * 没有跨请求状态 — "手动刷新"就是整个实时性模型.
 *
 * <h2>游标契约 (一期冻结)</h2>
 * 响应带 {@code cursor} (已消费到的字节, 恒指向行边界), 二期加 {@code fromOffset}
 * 参数即可做增量跟进, 响应形状不变 (PROPOSAL §9.2). 一期前端只展示不回传.
 *
 * <h2>行边界规则 (唯一一份, §9.3)</h2>
 * 首残行裁掉 / 尾半行留给下一轮 / 窗口无换行时整块展示 ——
 * 见 {@code #tail} 内注释, 每条规则背后都是一个"半个汉字"或"死循环"级别的坑.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileTailService {

    /**
     * tailBytes 的硬顶 — 纯防误配, 不是可调项 (yml 默认 256KB, 调大直接改 yml).
     * <p>
     * 不设顶的话, 配出 {@code >2GB} 的窗口时 {@code (int)} 转型会静默溢出成
     * 负数 → {@code readRange} 按 {@code length<=0} 返回空数组 →
     * 得到<b>无报错的空快照</b>; 即使不溢出, 一次性把 GB 级窗口拉进堆也不该发生.
     */
    private static final long MAX_TAIL_WINDOW_BYTES = 8L * 1024 * 1024;

    private final FileIoFactory fileIoFactory;
    private final TextDetector textDetector;
    private final StonePlusProperties properties;

    /**
     * 末尾快照 — 文本探测 + 读尾部窗口 + 行边界整理.
     *
     * @param elevated true=以 sudo/root 身份读取 (与 preview 同一语义)
     */
    public TailResponse tail(FileScope scope, String requestedPath,
                             CanonicalPathRef canonicalRef, boolean elevated) {
        try (FileIo io = fileIoFactory.open(scope, elevated)) {
            String canonical = io.canonical(requestedPath);
            canonicalRef.set(canonical);
            RemoteFileStat stat = io.stat(canonical);
            long size = stat.size();

            // 类型判定与 preview 同一套 (BINARY/UNKNOWN 拒绝, 无"强制查看"逃生门);
            // 降级采样走尾部 — "头 ASCII 尾 GBK" 的日志按头部探测解码尾部会整片乱码.
            // attrs 直接传入: 手动刷新每次都是真实远端往返, stat 只付一次
            TextDetector.DetectResult det = textDetector.detect(io, canonical, stat, size, true);
            switch (det.kind()) {
                case BINARY -> throw new BusinessException(ResultCode.FILE_NOT_TEXT,
                        "这是二进制文件, 无法按文本查看");
                case UNKNOWN -> throw new BusinessException(ResultCode.FILE_TYPE_UNDETECTED,
                        "无法判断此文件是否为文本文件, 已阻止查看以避免误读");
                case TEXT -> { /* 放行 */ }
            }

            // 钳进 [0, 8MB] — 防误配溢出 (见 MAX_TAIL_WINDOW_BYTES 注释); ≤0 当空窗口, 行为同空文件
            long windowBytes = Math.max(0,
                    Math.min(properties.getFile().getTailBytes(), MAX_TAIL_WINDOW_BYTES));
            int windowLen = (int) Math.min(windowBytes, size);
            long start = size - windowLen;
            byte[] window = windowLen == 0
                    ? new byte[0]
                    : io.readRange(canonical, start, windowLen);

            // ============ 行边界规则 (§9.3, 唯一一份) ============
            int firstNl = indexOf(window, (byte) '\n');
            int lastNl = lastIndexOf(window, (byte) '\n');
            boolean endsWithNewline = window.length > 0 && window[window.length - 1] == '\n';

            long offset = start;
            int contentStart = 0;
            int contentEnd = window.length;

            if (start > 0 && firstNl >= 0) {
                // 规则 ①: 首残行裁剪 — 窗口起点可能切在行中间 (甚至半个多字节字符上),
                // 从首个 \n 之后开始. tail -c 同样有这条缝, 我们把它裁掉而不是展示乱码.
                // 注: 窗口起点恰好落在行边界时会多裁一行, 下次刷新自愈, 不值得为此
                // 多读一个字节去判断 byte[start-1].
                contentStart = firstNl + 1;
                offset = start + contentStart;
            }
            if (!endsWithNewline && lastNl >= 0) {
                // 规则 ②: 尾半行留在原地 — content 止于最后一个 \n.
                // 正在写的那行没写完就展示出来, 下一轮刷新要重新对齐增量 (二期);
                // 一期每次都是全新快照, 这条只保证 content 永远是完整行.
                contentEnd = lastNl + 1;
            }
            // 规则 ③: 窗口内完全没有 \n (超长行碎片) — contentStart=0 / contentEnd=len,
            // offset=start. 整块就是一个半行, 裁成空反而没用; 原样展示, cursor 不前进.

            long cursor;
            if (firstNl < 0) {
                // 什么完整行都没消费到 (整块半行) — cursor 停在 offset
                cursor = offset;
            } else if (!endsWithNewline) {
                cursor = start + lastNl + 1L;
            } else {
                // 窗口到 EOF 且以 \n 结束 — 全部消费
                cursor = size;
            }
            // 两个不变量 (§9.2): truncated ≡ offset > 0; partialLine ≡ size > cursor
            boolean truncated = offset > 0;
            boolean partialLine = size > cursor;

            byte[] contentBytes = (contentStart == 0 && contentEnd == window.length)
                    ? window
                    : java.util.Arrays.copyOfRange(window, contentStart,
                            Math.max(contentStart, contentEnd));

            return new TailResponse(TextKind.TEXT, det.encoding(), size, offset, cursor,
                    decode(contentBytes, det.encoding()), truncated, partialLine, false);
        }
    }

    // ============== 内部 ==============

    private static int indexOf(byte[] buf, byte b) {
        for (int i = 0; i < buf.length; i++) {
            if (buf[i] == b) {
                return i;
            }
        }
        return -1;
    }

    private static int lastIndexOf(byte[] buf, byte b) {
        for (int i = buf.length - 1; i >= 0; i--) {
            if (buf[i] == b) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 按探测编码解码 — {@code new String(bytes, charset)} 对畸形序列按
     * REPLACE 兜底 (不会抛异常). 行对齐后理论上不会切进多字节字符中间,
     * 但 GBK 的第二字节范围与 ASCII 重叠 (0x40-0x7E / 0x80-0xFE), 极端情况
     * 仍可能命中 — 兜底成替换符, 绝不能把整个请求打成 500.
     * 编码未知 / 不受 JVM 支持时退 UTF-8 (与 {@code FileBrowserService.decode} 同口径).
     */
    private String decode(byte[] content, String encoding) {
        if (encoding == null) {
            return new String(content, StandardCharsets.UTF_8);
        }
        try {
            return new String(content, Charset.forName(encoding));
        } catch (Exception e) {
            log.debug("[file] 编码 {} 不受支持, 退 UTF-8", encoding);
            return new String(content, StandardCharsets.UTF_8);
        }
    }
}
