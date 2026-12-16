package io.github.alablan.stoneplus.file.detect;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.TextKind;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 文件类型探测器 — TEXT / BINARY / UNKNOWN 三态 (SPEC_FILE_MANAGEMENT §3).
 * <p>
 * 四条硬约束的前提: 二进制文件被编辑器截断重写 = 损坏生产文件. 所以
 * BINARY 与 UNKNOWN 必须分开 (前者"判断过了是二进制", 后者"探测自己挂了"),
 * 且<b>不提供"强制编辑"逃生门</b> — 宁可拦错一个, 不可损坏一个.
 * <p>
 * 探测策略: 主策略 {@code file -b --mime-encoding} (透出编码) → 降级读前 8KB
 * 判 NUL / 可打印率 → 双双失败 UNKNOWN. 路径必须 shellQuote.
 * <p>
 * V13.5: 远端原语经 {@link FileIo} 抽象进来 —— 普通通道 (SFTP) 与 sudo 高权限通道
 * 共用<b>同一套判定规则</b>, "用了 sudo 就可能损坏文件"是不可能的.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TextDetector {

    /** 降级探测读取的前缀字节数 */
    private static final int SNIFF_BYTES = 8 * 1024;
    /** 可打印率阈值 (ASCII 可见字符 + 常见空白; 中文 UTF-8 按续字节算可打印) */
    private static final double PRINTABLE_RATIO_THRESHOLD = 0.85;

    private final StonePlusProperties properties;

    /**
     * 探测结果 record — 轻量 (不读全量内容), content 由浏览器服务按需读取.
     *
     * @param kind      三态
     * @param encoding  探测到的编码 (主策略成功时非空; 降级判定为 null=未知)
     * @param tooLarge  超过在线编辑上限 (仍判定类型, 但编辑被拒)
     */
    public record DetectResult(TextKind kind, String encoding, boolean tooLarge) {
    }

    /**
     * 探测指定文件 (默认头部采样 — 既有调用方零改动).
     */
    public DetectResult detect(FileIo io, String canonical, long size) {
        return detect(io, canonical, size, false);
    }

    /**
     * 探测指定文件.
     * <p>
     * V13.5: 通道无关 —— 普通 SFTP 与 sudo 高权限两条通道都通过 {@link FileIo} 进来,
     * 探测策略只有这一份 (二进制判定规则不该因为"用了 sudo"而不同).
     *
     * @param io             已解析目标路径的读写通道
     * @param canonical      canonical 后的路径
     * @param size           文件大小 (属性已由调用方取过)
     * @param sampleFromTail true=降级采样读<b>尾部</b> 8KB (tail 场景用) —
     *                       "头 ASCII 尾 GBK" 的中文应用日志很常见, 按头部探测的
     *                       编码去解码尾部就是整片乱码. 主策略
     *                       {@code file --mime-encoding} 仍按头部 (file 命令没有
     *                       尾部采样口), 头二进制尾文本的文件依然整体拒绝 — 已知边界.
     */
    public DetectResult detect(FileIo io, String canonical, long size, boolean sampleFromTail) {
        return detect(io, canonical, io.stat(canonical), size, sampleFromTail);
    }

    /**
     * attrs 已由调用方取过时走这个口 — tail 每次刷新都是真实远端往返,
     * stat 没必要付两次 (preview 的既有双 stat 模式不在本口修复范围).
     * 判定规则与 4 参口完全同一份.
     */
    public DetectResult detect(FileIo io, String canonical, RemoteFileStat attrs,
                               long size, boolean sampleFromTail) {
        boolean tooLarge = size > properties.getFile().getMaxEditBytes();

        // 非普通文件 (目录 / 软链 / 设备) — "不可编辑"是显然的, 直接 BINARY
        if (!attrs.regularFile()) {
            return new DetectResult(TextKind.BINARY, null, tooLarge);
        }

        // ① 主策略: file -b --mime-encoding
        String encoding = probeByFileCommand(io, canonical);
        if (encoding != null) {
            if ("binary".equals(encoding)) {
                return new DetectResult(TextKind.BINARY, null, tooLarge);
            }
            if ("unknown-8bit".equals(encoding)) {
                // 8bit 但无法识别编码 — 无法保真回写, 按 BINARY 拒绝 (按 UTF-8 重写即静默损坏)
                return new DetectResult(TextKind.BINARY, null, tooLarge);
            }
            return new DetectResult(TextKind.TEXT, encoding, tooLarge);
        }

        // ② 降级: 采样判 NUL / 可打印率 (preview 读头部 / tail 读尾部)
        try {
            byte[] sniff = sampleFromTail
                    ? io.readRange(canonical, Math.max(0, size - SNIFF_BYTES),
                            (int) Math.min(SNIFF_BYTES, size))
                    : io.readPrefix(canonical, SNIFF_BYTES);
            if (sniff.length == 0) {
                // 空文件当文本 (0 字节不存在"损坏"问题)
                return new DetectResult(TextKind.TEXT, null, tooLarge);
            }
            if (containsNul(sniff)) {
                return new DetectResult(TextKind.BINARY, null, tooLarge);
            }
            if (printableRatio(sniff) < PRINTABLE_RATIO_THRESHOLD) {
                return new DetectResult(TextKind.BINARY, null, tooLarge);
            }
            return new DetectResult(TextKind.TEXT, null, tooLarge);
        } catch (Exception e) {
            // ③ 主策略与降级都失败 → UNKNOWN
            log.warn("[file] 文本探测主策略与降级均失败: {} — {}", canonical, e.toString());
            return new DetectResult(TextKind.UNKNOWN, null, tooLarge);
        }
    }

    /**
     * {@code file -b --mime-encoding} — 返回编码名 / "binary" / null (不可用).
     * <p>
     * 命令本身的执行差异 (SFTP-exec vs sudo-exec) 已经收在 {@link FileIo#mimeEncoding} 里,
     * 这里只保留<b>探测策略</b>: 非零退出 / 输出不可用一律返回 null 走降级.
     */
    private String probeByFileCommand(FileIo io, String canonical) {
        String out = io.mimeEncoding(canonical);
        if (out == null) {
            return null;
        }
        out = out.trim().toLowerCase();
        if (out.isEmpty() || out.contains("cannot open") || out.contains("unable")) {
            return null;
        }
        return out;
    }

    private boolean containsNul(byte[] buf) {
        for (byte b : buf) {
            if (b == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 可打印率 — UTF-8 中文按续字节计 (0x80+ 均视为可打印):
     * 拒绝的是 NUL / 控制字节 / 乱码字节流, 不是非 ASCII.
     */
    private double printableRatio(byte[] buf) {
        int printable = 0;
        for (byte b : buf) {
            int v = b & 0xFF;
            // TAB / LF / CR / FF / 其他可见或 UTF-8 多字节
            if (v == 0x09 || v == 0x0A || v == 0x0C || v == 0x0D || v >= 0x20) {
                printable++;
            }
        }
        return buf.length == 0 ? 1.0 : (double) printable / buf.length;
    }
}
