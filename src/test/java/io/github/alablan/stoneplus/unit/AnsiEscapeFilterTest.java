package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.terminal.input.AnsiEscapeFilter;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ANSI 转义剥离测试 — 跨帧状态机 (GROUND/ESC/CSI/OSC).
 * <p>
 * 控制序列按字节处理, 故统一用 ISO-8859-1 保字节; 转义序列由人工拼字节.
 */
class AnsiEscapeFilterTest {

    private final AnsiEscapeFilter filter = new AnsiEscapeFilter();

    private String filter(String s) {
        byte[] in = s.getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = filter.filter(in, 0, in.length);
        return out == null ? "" : new String(out, StandardCharsets.ISO_8859_1);
    }

    @Test
    void passesThroughPlainText() {
        assertEquals("ls -l", filter("ls -l"));
    }

    @Test
    void stripsCsiSequence() {
        // ESC[2J = 清屏
        assertEquals("ls", filter("ls\u001b[2J"));
    }

    @Test
    void stripsCsiWithParamsAndIntermediates() {
        // ESC[?25h = 显示光标: '?' 与数字均为参数字节 (<0x40), 'h' 是终止符
        assertEquals("", filter("\u001b[?25h"));
    }

    @Test
    void stripsOscTerminatedByBel() {
        // ESC]0;title BEL = 设置窗口标题 (xterm 补全菜单常见)
        assertEquals("abc", filter("abc\u001b]0;title\u0007"));
    }

    @Test
    void stripsOscTerminatedBySt() {
        // ST = ESC \ : OSC 态中 ESC 被静默消费, '\' 回到 GROUND
        assertEquals("abc", filter("abc\u001b]0;title\u001b\\"));
    }

    @Test
    void stripsSingleCharEscape() {
        // ESC 7 = 保存光标位置
        assertEquals("a", filter("a\u001b7"));
    }

    @Test
    void escFollowedByNonEscapeByteSwallowsBoth() {
        // 用户单独敲 ESC 后紧跟的普通字节一起被吞 — 刻意行为 (宁可漏删不可误记),
        // 见 AnsiEscapeFilter case ESC 注释
        assertEquals("", filter("\u001b\r"));
    }

    @Test
    void csiSequenceSplitAcrossFrames() {
        byte[] p1 = {'\u001b', '[', '2'};
        byte[] out1 = filter.filter(p1, 0, p1.length);
        assertNull(out1, "半截 CSI 应整体吞掉");

        byte[] p2 = {'J', 'l', 's'};
        byte[] out2 = filter.filter(p2, 0, p2.length);
        assertEquals("ls", new String(out2, StandardCharsets.ISO_8859_1));
    }

    @Test
    void plainBytesNeverLost() {
        // 混合场景: 剥离转义的同时正常字节必须一字不差
        assertEquals("echo hello", filter("ec\u001b[1;31mho hello"));
    }
}
