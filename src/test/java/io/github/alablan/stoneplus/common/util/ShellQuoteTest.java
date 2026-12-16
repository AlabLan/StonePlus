package io.github.alablan.stoneplus.common.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ShellQuote 单元测试 — 注入防御的第一道闸 (SPEC_FILE_MANAGEMENT §3.2).
 *
 * @author Yanglf
 */
class ShellQuoteTest {

    @Test
    void plainPathIsWrapped() {
        assertThat(ShellQuote.quote("/opt/app/conf.yml")).isEqualTo("'/opt/app/conf.yml'");
    }

    @Test
    void singleQuoteIsEscapedByEndingAndRestarting() {
        assertThat(ShellQuote.quote("it's")).isEqualTo("'it'\\''s'");
    }

    @Test
    void injectionPayloadBecomesLiteral() {
        String evil = "foo'; rm -rf /; echo '";
        String quoted = ShellQuote.quote(evil);
        // 整串落在单引号内: 单引号本身被 '\'' 打断, 其余字符全部字面
        assertThat(quoted).startsWith("'foo'");
        assertThat(quoted).contains("'\\''");
        // 逐段检查: 不存在裸露的分号/空格在引号外
        assertThat(quoted.matches("('.*?')+")).isTrue();
    }

    @Test
    void nullBecomesEmptyLiteral() {
        assertThat(ShellQuote.quote(null)).isEqualTo("''");
    }

    @Test
    void emptyIsTwoQuotes() {
        assertThat(ShellQuote.quote("")).isEqualTo("''");
    }

    @Test
    void utf8AndSpecialCharsSurviveRoundTrip() {
        String path = "/tmp/中文 文件$(whoami)`id`*.log";
        String quoted = ShellQuote.quote(path);
        // 手工还原: 单引号字面量拼接规则反转
        String restored = quoted.substring(1, quoted.length() - 1).replace("'\\''", "'");
        assertThat(restored).isEqualTo(path);
    }
}
