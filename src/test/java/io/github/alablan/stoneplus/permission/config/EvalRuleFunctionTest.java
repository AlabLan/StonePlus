package io.github.alablan.stoneplus.permission.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EvalRuleFunction 全量实现单测 (同类企业级权限库三宗罪防线):
 * 编译缓存命中 / 严格布尔 / 异常 fail-closed / 自定义函数边界.
 *
 * @author Yanglf
 */
class EvalRuleFunctionTest {

    // ============ 严格布尔 ============

    @Test
    void nonBooleanResult_isFalse() {
        // 算术表达式结果为数字 — 绝不允许"非空即真"式越权转换
        assertThat(EvalRuleFunction.evaluate("1 + 1", Map.of())).isFalse();
        assertThat(EvalRuleFunction.evaluate("'yes'", Map.of())).isFalse();
        assertThat(EvalRuleFunction.evaluate("1 < 2", Map.of())).isTrue();
        assertThat(EvalRuleFunction.evaluate("1 > 2", Map.of())).isFalse();
    }

    @Test
    void blankRule_isTrue_consistentWithNoRuleShortCircuit() {
        assertThat(EvalRuleFunction.evaluate(null, Map.of())).isTrue();
        assertThat(EvalRuleFunction.evaluate("  ", Map.of())).isTrue();
    }

    // ============ 异常 fail-closed ============

    @Test
    void evaluationException_isFalse() {
        // 引用不存在的变量 → 运行时异常 → fail-closed
        assertThat(EvalRuleFunction.evaluate("user.role == 'ADMIN'", Map.of())).isFalse();
    }

    @Test
    void compileError_isFalse_andNotCached() {
        int before = EvalRuleFunction.compiledCacheSize();
        assertThat(EvalRuleFunction.evaluate("1 +* 2", Map.of())).isFalse();
        assertThat(EvalRuleFunction.compiledCacheSize()).isEqualTo(before);
    }

    // ============ 编译缓存 ============

    @Test
    void compileCache_hitsOnRepeatedExpression() {
        EvalRuleFunction.clearCompiledCache();
        String rule = "user.role == 'SYS_TEST_CACHE'";
        Map<String, Object> ctx = Map.of("user", Map.of("role", "SYS_TEST_CACHE"));
        int before = EvalRuleFunction.compiledCacheSize();
        assertThat(EvalRuleFunction.evaluate(rule, ctx)).isTrue();
        assertThat(EvalRuleFunction.compiledCacheSize()).isEqualTo(before + 1);
        // 第二次 / 第三次同一表达式 — 缓存不增长
        EvalRuleFunction.evaluate(rule, ctx);
        EvalRuleFunction.evaluate(rule, Map.of("user", Map.of("role", "OTHER")));
        assertThat(EvalRuleFunction.compiledCacheSize()).isEqualTo(before + 1);
    }

    // ============ 自定义函数边界 (经 Aviator 表达式链路) ============

    @Test
    void ipMatch_boundaries() {
        assertThat(EvalRuleFunction.evaluate("ipMatch('10.20.1.5', '10.0.0.0/8')", Map.of())).isTrue();
        assertThat(EvalRuleFunction.evaluate("ipMatch('192.168.1.5', '10.0.0.0/8')", Map.of())).isFalse();
        // 非法 cidr / 非法 ip → false (不抛)
        assertThat(EvalRuleFunction.evaluate("ipMatch('not-an-ip', '10.0.0.0/8')", Map.of())).isFalse();
        assertThat(EvalRuleFunction.evaluate("ipMatch('10.0.0.1', '10.0.0.0/33')", Map.of())).isFalse();
        assertThat(EvalRuleFunction.evaluate("ipMatch('10.0.0.1', '10.0.0.1')", Map.of())).isTrue();
    }

    @Test
    void timeBetween_boundaries() {
        // 2026-01-05 12:00:00 UTC ≈ epoch; 用系统默认时区换算动态构造 in/out
        long now = System.currentTimeMillis();
        java.time.ZonedDateTime zdt = java.time.Instant.ofEpochMilli(now)
                .atZone(java.time.ZoneId.systemDefault());
        String inStart = "%02d:00".formatted(Math.max(0, zdt.getHour() - 1));
        String inEnd = "%02d:59".formatted(Math.min(23, zdt.getHour() + 1));
        assertThat(EvalRuleFunction.evaluate(
                "timeBetween(" + now + ", '" + inStart + "', '" + inEnd + "')", Map.of())).isTrue();
        // 跨零点区间: 23:00-06:00, 正午必不在其中
        long noon = zdt.withHour(12).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli();
        assertThat(EvalRuleFunction.evaluate(
                "timeBetween(" + noon + ", '23:00', '06:00')", Map.of())).isFalse();
        long midnight = zdt.withHour(0).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli();
        assertThat(EvalRuleFunction.evaluate(
                "timeBetween(" + midnight + ", '23:00', '06:00')", Map.of())).isTrue();
        // 入参非法 → false
        assertThat(EvalRuleFunction.evaluate("timeBetween('bogus', '09:00', '18:00')", Map.of())).isFalse();
        assertThat(EvalRuleFunction.evaluate("timeBetween(" + now + ", '9点', '18:00')", Map.of())).isFalse();
    }

    @Test
    void dateBetween_boundaries() {
        java.time.LocalDate today = java.time.LocalDate.now();
        String todayStr = today.toString();
        long now = System.currentTimeMillis();
        // 纯日期闭区间: 今日包含在 [今日, 今日]
        assertThat(EvalRuleFunction.evaluate(
                "dateBetween(" + now + ", '" + todayStr + "', '" + todayStr + "')", Map.of())).isTrue();
        String yesterday = today.minusDays(1).toString();
        assertThat(EvalRuleFunction.evaluate(
                "dateBetween(" + now + ", '" + yesterday + "', '" + yesterday + "')", Map.of())).isFalse();
        // 非法 → false
        assertThat(EvalRuleFunction.evaluate(
                "dateBetween(" + now + ", '2026-13-45', '" + todayStr + "')", Map.of())).isFalse();
    }

    // ============ RuleFunctions 纯逻辑直打 ============

    @Test
    void ipMatch_pureLogic() {
        assertThat(RuleFunctions.ipMatch("10.1.2.3", "10.0.0.0/8")).isTrue();
        assertThat(RuleFunctions.ipMatch("10.255.255.255", "10.0.0.0/8")).isTrue();
        assertThat(RuleFunctions.ipMatch("11.0.0.0", "10.0.0.0/8")).isFalse();
        assertThat(RuleFunctions.ipMatch("10.1.2.3", "0.0.0.0/0")).isTrue();
        assertThat(RuleFunctions.ipMatch("10.1.2.3", "10.1.2.3/32")).isTrue();
        assertThat(RuleFunctions.ipMatch("10.1.2.3", null)).isFalse();
        assertThat(RuleFunctions.ipMatch(null, "10.0.0.0/8")).isFalse();
        assertThat(RuleFunctions.ipMatch("10.1.2.256", "10.0.0.0/8")).isFalse();
    }
}
