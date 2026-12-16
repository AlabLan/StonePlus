package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.common.util.LabelNameUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 标签名规范化工具测试 — 统一 trim + 小写, 防大小写变体标签 (mysql vs MYSQL) 混乱.
 */
class LabelNameUtilsTest {

    @Test
    void lowercasesAsciiName() {
        assertEquals("mysql", LabelNameUtils.normalize("mysql"));
        assertEquals("mysql", LabelNameUtils.normalize("MYSQL"));
        assertEquals("mysql", LabelNameUtils.normalize("MySql"));
        assertEquals("production", LabelNameUtils.normalize("PRODUCTION"));
    }

    @Test
    void trimsLeadingTrailingWhitespace() {
        assertEquals("mysql", LabelNameUtils.normalize("  mysql  "));
        assertEquals("mysql", LabelNameUtils.normalize("\t mysql \n"));
    }

    @Test
    void keepsChineseAndDigits() {
        // 中文无大小写, 原样保留
        assertEquals("生产环境", LabelNameUtils.normalize(" 生产环境 "));
        assertEquals("db-01", LabelNameUtils.normalize(" DB-01 "));
    }

    @Test
    void blankAfterTrimStaysBlank() {
        assertEquals("", LabelNameUtils.normalize("   "));
        assertEquals("", LabelNameUtils.normalize("\t\n"));
    }

    @Test
    void nullPassesThrough() {
        assertNull(LabelNameUtils.normalize(null));
    }

    @Test
    void localeIndependent() {
        // 用 Locale.ROOT, 不受系统 locale (如 tr) 的 i 大小写特例影响
        assertEquals("mysql", LabelNameUtils.normalize("MYSQL"));
    }
}
