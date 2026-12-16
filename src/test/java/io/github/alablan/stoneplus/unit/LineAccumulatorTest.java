package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.terminal.input.LineAccumulator;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 行累积器测试 — 审计入站管道的切行语义.
 * <p>
 * 重点覆盖: 跨帧累积 / CRLF 归一 / UTF-8 按字符退格 (非按字节) /
 * Ctrl+C / Ctrl+U 作废当前行 / 控制字节不进命令文本.
 */
class LineAccumulatorTest {

    private final List<String> lines = new ArrayList<>();
    private final LineAccumulator acc = new LineAccumulator(lines::add);

    private void feed(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        acc.feed(b, 0, b.length);
    }

    @Test
    void flushesOnLf() {
        feed("ls\n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void crAloneFlushes() {
        feed("ls\r");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void crlfCountsAsOne() {
        feed("ls\r\n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void multipleLinesInSingleFeed() {
        feed("ls\npwd\n");
        assertEquals(List.of("ls", "pwd"), lines);
    }

    @Test
    void crossFrameAccumulation() {
        feed("ca");
        feed("t x\n");
        assertEquals(List.of("cat x"), lines);
    }

    @Test
    void emptyLineNotEmitted() {
        feed("\n\nls\n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void lineIsTrimmed() {
        feed("  ls  \n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void backspaceAscii() {
        feed("lss\b\b\n");
        assertEquals(List.of("l"), lines);
    }

    @Test
    void backspaceRemovesWholeUtf8CharNotByte() {
        // "好" 占 3 字节: 一次退格必须删掉整个字符,
        // 按字节回退会把下一行开头的字节撞成乱码
        feed("你好\b世界\n");
        assertEquals(List.of("你世界"), lines);
    }

    @Test
    void backspaceOnEmptyBufferIsNoop() {
        feed("\b\bls\n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void ctrlCDiscardsCurrentLine() {
        // 0x03 (ETX) = Ctrl+C: 被掐掉的半截命令用户没有真正执行, 不产生审计记录
        feed("rm -rf\u0003ls -l\n");
        assertEquals(List.of("ls -l"), lines);
    }

    @Test
    void ctrlUDiscardsCurrentLine() {
        // 0x15 (NAK) = Ctrl+U
        feed("secret\u0015sudo -S\n");
        assertEquals(List.of("sudo -S"), lines);
    }

    @Test
    void controlBytesBelowSpaceNotRecorded() {
        // 0x01 等控制字节已由 Handler 原样透传给远端, 审计侧只是不记录
        feed("l\u0001s\n");
        assertEquals(List.of("ls"), lines);
    }

    @Test
    void tabIsKept() {
        feed("ls\t-l\n");
        assertEquals(List.of("ls\t-l"), lines);
    }
}
