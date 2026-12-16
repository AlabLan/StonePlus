package io.github.alablan.stoneplus.permission.condition;

import io.github.alablan.stoneplus.auth.ClientInfoExtractor;
import io.github.alablan.stoneplus.auth.UserAgentParser;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.EvalRuleFunction;
import io.github.alablan.stoneplus.permission.ctx.ContextAssembler;
import io.github.alablan.stoneplus.permission.ctx.EnvComputedAttributeProvider;
import io.github.alablan.stoneplus.permission.ctx.EnvRawAttributeProvider;
import io.github.alablan.stoneplus.permission.ctx.UserStaticAttributeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ConditionCodecEngine 单测: 嵌套 AND/OR / 函数调用 / 字面量化防注入 / 白名单收紧.
 *
 * @author Yanglf
 */
class ConditionCodecTest {

    private ConditionCodecEngine codec;
    private ContextAssembler assembler;

    @BeforeEach
    void setUp() {
        EnvComputedAttributeProvider computed = new EnvComputedAttributeProvider();
        assembler = new ContextAssembler(
                List.of(new UserStaticAttributeProvider(),
                        new EnvRawAttributeProvider(new ClientInfoExtractor(), new UserAgentParser()),
                        computed),
                computed);
        codec = new ConditionCodecEngine(assembler);
    }

    @Test
    void simple_operators_compile() {
        assertThat(codec.encode(new ConditionNode.Simple("user.status", ConditionOperator.EQ, "ACTIVE")))
                .isEqualTo("user.status == 'ACTIVE'");
        assertThat(codec.encode(new ConditionNode.Simple("env.hourOfDay", ConditionOperator.GE, 9)))
                .isEqualTo("env.hourOfDay >= 9");
        assertThat(codec.encode(new ConditionNode.Simple("env.isWorkTime", ConditionOperator.EQ, true)))
                .isEqualTo("env.isWorkTime == true");
        assertThat(codec.encode(new ConditionNode.Simple("user.username", ConditionOperator.IN, List.of("a", "b"))))
                .isEqualTo("include(seq.list('a', 'b'), user.username)");
        assertThat(codec.encode(new ConditionNode.Simple("user.email", ConditionOperator.ENDS_WITH, "@x.com")))
                .isEqualTo("string.endsWith(user.email, '@x.com')");
    }

    @Test
    void nestedComposite_precedenceParenthesized() {
        ConditionNode node = new ConditionNode.Composite(ConditionNode.Composite.Logic.AND, List.of(
                new ConditionNode.Simple("user.status", ConditionOperator.EQ, "ACTIVE"),
                new ConditionNode.Composite(ConditionNode.Composite.Logic.OR, List.of(
                        new ConditionNode.Simple("env.hourOfDay", ConditionOperator.GE, 9),
                        new ConditionNode.Simple("env.hourOfDay", ConditionOperator.LT, 6)))));
        String expr = codec.encode(node);
        assertThat(expr).isEqualTo(
                "(user.status == 'ACTIVE' && (env.hourOfDay >= 9 || env.hourOfDay < 6))");
        // 语义验证: 嵌套 Map ctx 求值
        assertThat(EvalRuleFunction.evaluate(expr,
                Map.of("user", Map.of("status", "ACTIVE"), "env", Map.of("hourOfDay", 10)))).isTrue();
        assertThat(EvalRuleFunction.evaluate(expr,
                Map.of("user", Map.of("status", "ACTIVE"), "env", Map.of("hourOfDay", 8)))).isFalse();
        assertThat(EvalRuleFunction.evaluate(expr,
                Map.of("user", Map.of("status", "LOCKED"), "env", Map.of("hourOfDay", 10)))).isFalse();
    }

    @Test
    void functionCall_compiles() {
        assertThat(codec.encode(new ConditionNode.FunctionCall(
                ConditionFunctionKind.IP_MATCH, "env.ip", "10.0.0.0/8", null)))
                .isEqualTo("ipMatch(env.ip, '10.0.0.0/8')");
        assertThat(codec.encode(new ConditionNode.FunctionCall(
                ConditionFunctionKind.TIME_BETWEEN, "env.timestamp", "09:00", "18:00")))
                .isEqualTo("timeBetween(env.timestamp, '09:00', '18:00')");
        assertThatThrownBy(() -> codec.encode(new ConditionNode.FunctionCall(
                ConditionFunctionKind.TIME_BETWEEN, "env.timestamp", "09:00", null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.CONDITION_INVALID);
    }

    @Test
    void stringValueEscaping_blocksInjection() {
        // 经典注入载荷: 若不做字面量化会变成 " || true || " 拼接
        String payload = "' || '1' == '1";
        String expr = codec.encode(new ConditionNode.Simple("user.username", ConditionOperator.EQ, payload));
        // 转义后整个载荷是一个字面量, 与真实用户名不等 → false
        assertThat(EvalRuleFunction.evaluate(expr, Map.of("user", Map.of("username", "admin")))).isFalse();
        // 但与载荷字面相同的值相等 → true (证明是字面量比较而非语法破坏)
        assertThat(EvalRuleFunction.evaluate(expr, Map.of("user", Map.of("username", payload)))).isTrue();
        // 反斜杠 + 单引号混合
        String tricky = "a'b\\c";
        String expr2 = codec.encode(new ConditionNode.Simple("user.username", ConditionOperator.EQ, tricky));
        assertThat(EvalRuleFunction.evaluate(expr2, Map.of("user", Map.of("username", tricky)))).isTrue();
        assertThat(EvalRuleFunction.evaluate(expr2, Map.of("user", Map.of("username", "a'bc")))).isFalse();
    }

    @Test
    void invalidInputs_rejected() {
        // 未知属性键
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Simple("sys.eval", ConditionOperator.EQ, "x")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.CONDITION_INVALID);
        // 属性键形态非法 (注入标识符)
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Simple("user.role; sys.exit(1)", ConditionOperator.EQ, "x")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.CONDITION_INVALID);
        // 空组合
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Composite(ConditionNode.Composite.Logic.AND, List.of())))
                .isInstanceOf(BusinessException.class);
        // GT 用字符串值
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Simple("env.hourOfDay", ConditionOperator.GT, "9")))
                .isInstanceOf(BusinessException.class);
        // IN 空数组
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Simple("user.role", ConditionOperator.IN, List.of())))
                .isInstanceOf(BusinessException.class);
        // 值类型不支持 (Map)
        assertThatThrownBy(() -> codec.encode(
                new ConditionNode.Simple("user.role", ConditionOperator.EQ, Map.of("a", 1))))
                .isInstanceOf(BusinessException.class);
    }
}
