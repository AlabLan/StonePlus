package io.github.alablan.stoneplus.terminal.input;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * 行累积器 — 入站管道终点: 把字节流切成"一行命令".
 * <p>
 * 职责:
 * <ul>
 *     <li><b>跨帧累积</b> — 一个命令可能分多个 WebSocket 帧到达, 攒到回车才成行</li>
 *     <li><b>行编辑</b> — 退格 (DEL/BS) 从累积缓冲回退<b>一个 UTF-8 字符</b>
 *         (不是一字节: 中文字符 3 字节, 按字节回退会把下一行开头的字节撞成乱码)</li>
 *     <li><b>控制键</b> — Ctrl+C / Ctrl+U 清空当前行 (该行不产生审计记录,
 *         与终端行为一致: 被 Ctrl+C 掐掉的半截命令用户没有真正执行)</li>
 *     <li><b>CRLF 归一</b> — 回车常以 {@code \r\n} 成对到达, 只切一次行</li>
 * </ul>
 * <p>
 * 解码时机是刻意安排的: <b>累积期间全按字节处理, 切出行后才 UTF-8 解码</b> —
 * 多字节字符跨帧时不会在中间被错误解码.
 *
 * @author Yanglf
 */
public class LineAccumulator {

    private static final byte CR = 0x0d;
    private static final byte LF = 0x0a;
    private static final byte BS = 0x08;
    private static final byte DEL = 0x7f;
    private static final byte ETX = 0x03;
    private static final byte NAK = 0x15;
    private static final byte TAB = 0x09;

    private final Consumer<String> lineConsumer;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream(256);
    /** 上一字节是否触发了切行 — 用于把紧随 CR 的 LF 识别为 CRLF 尾巴 */
    private boolean justFlushed;

    public LineAccumulator(Consumer<String> lineConsumer) {
        this.lineConsumer = lineConsumer;
    }

    public void feed(byte[] chunk, int offset, int length) {
        for (int i = 0; i < length; i++) {
            byte b = chunk[offset + i];
            if (b == CR || b == LF) {
                if (justFlushed) {
                    // CRLF 的第二个字节, 不再切一次
                    continue;
                }
                flushLine();
                justFlushed = true;
                continue;
            }
            justFlushed = false;
            if (b == DEL || b == BS) {
                backspace();
            } else if (b == ETX || b == NAK) {
                // Ctrl+C / Ctrl+U: 当前行作废 (不审计), 与真实终端行为一致
                line.reset();
            } else if ((b & 0xFF) >= 0x20 || b == TAB) {
                // 必须无符号比较: byte 是有符号的, 中文等非 ASCII 字节 (0x80-0xFF)
                // 在 Java 里是负数, 直接 b >= 0x20 会把它们全部当成控制字节丢弃,
                // 中文命令会整段消失 (实测 bug, 见 LineAccumulatorTest)
                line.write(b);
            }
            // 其余 < 0x20 的控制字节不进命令文本 — 但它们已由 Handler 原样透传给远端,
            // 这里只是不记录
        }
    }

    /** 把累积中的字节产出为一行 (UTF-8 解码), 空行不回调 */
    private void flushLine() {
        byte[] bytes = line.toByteArray();
        line.reset();
        String text = new String(bytes, StandardCharsets.UTF_8).trim();
        if (!text.isEmpty()) {
            lineConsumer.accept(text);
        }
    }

    /**
     * 退格 — 按字符回退而非按字节: 从末尾剥掉 UTF-8 续字节 (10xxxxxx),
     * 使删除对齐到字符首字节.
     */
    private void backspace() {
        byte[] buf = line.toByteArray();
        if (buf.length == 0) {
            return;
        }
        int keep = buf.length - 1;
        while (keep > 0 && (buf[keep] & 0xC0) == 0x80) {
            keep--;
        }
        line.reset();
        if (keep > 0) {
            line.write(buf, 0, keep);
        }
    }
}
