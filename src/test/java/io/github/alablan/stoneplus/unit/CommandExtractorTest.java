package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.terminal.input.CommandExtractor;
import io.github.alablan.stoneplus.terminal.redact.OptionPasswordRedactor;
import io.github.alablan.stoneplus.terminal.redact.RedactionChain;
import io.github.alablan.stoneplus.terminal.redact.SshpassRedactor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命令提取器测试 — ANSI 剥离 → 切行 → 脱敏 → 回调 的完整入站管道.
 * <p>
 * 重点覆盖 {@code sudo -S} 跨行密码脱敏 (expectPassword 状态机) 与跨帧/中文行.
 */
class CommandExtractorTest {

    private final RedactionChain chain = new RedactionChain(List.of(
            new SshpassRedactor(), new OptionPasswordRedactor()));

    private final List<String> commands = new ArrayList<>();
    private final List<Boolean> redacted = new ArrayList<>();

    private final CommandExtractor extractor =
            new CommandExtractor(chain, (cmd, r) -> {
                commands.add(cmd);
                redacted.add(r);
            });

    private void feed(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        extractor.feed(b, 0, b.length);
    }

    @Test
    void plainLineForwarded() {
        feed("ls -l\n");
        assertEquals(List.of("ls -l"), commands);
        assertFalse(redacted.get(0));
    }

    @Test
    void sudoSNextLineFullyMasked() {
        // sudo -S 的密码从 stdin 读, 是紧随的下一行 — 整体替换, 不进正则猜
        feed("sudo -S ls\n");
        feed("mypassword\n");
        assertEquals(List.of("sudo -S ls", "******"), commands);
        assertFalse(redacted.get(0));
        assertTrue(redacted.get(1));
    }

    @Test
    void passwordLineDoesNotExtendExpectation() {
        // 密码行本身不应触发新的 expectPassword (否则后面命令全被误抹)
        feed("sudo -S ls\npassword\npwd\n");
        assertEquals(List.of("sudo -S ls", "******", "pwd"), commands);
        assertFalse(redacted.get(2));
    }

    @Test
    void inlinePasswordOptionMasked() {
        feed("mysql -u root -psecret -e 'select 1'\n");
        assertEquals(List.of("mysql -u root -p****** -e 'select 1'"), commands);
        assertTrue(redacted.get(0));
    }

    @Test
    void ansiStrippedBeforeLineAssembly() {
        // 方向键上翻 + 清行是 xterm 常见输入, 不是命令内容
        feed("\u001b[A\u001b[2Kls\n");
        assertEquals(List.of("ls"), commands);
    }

    @Test
    void backspaceAcrossFrames() {
        feed("lss");
        feed("\b\b\n");
        assertEquals(List.of("l"), commands);
    }

    @Test
    void chineseLineSurvives() {
        feed("echo 你好世界\n");
        assertEquals(List.of("echo 你好世界"), commands);
    }

    @Test
    void multipleLinesSingleFeed() {
        feed("ls\npwd\n");
        assertEquals(List.of("ls", "pwd"), commands);
    }
}
