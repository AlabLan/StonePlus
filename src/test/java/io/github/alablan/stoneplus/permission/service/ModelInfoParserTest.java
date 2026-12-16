package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.ModelInfoVO;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ModelInfoParser 单测 (Policy Inspector SPEC §5 — ModelInfoParseTest).
 * 锚定真实 model.conf: 五节/tokens/functions 解析正确; 未知 section 忽略; 必需节缺失 fail-closed.
 *
 * @author Yanglf
 */
class ModelInfoParserTest {

    private static String realModelText() {
        try {
            return new String(new ClassPathResource("casbin/model.conf").getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void realModelConf_parsesAllSections() {
        ModelInfoVO model = ModelInfoParser.parse(realModelText());

        assertThat(model.raw()).isEqualTo(realModelText());
        assertThat(model.requestDefinition()).isEqualTo("r = sub, obj, ctx");
        assertThat(model.requestTokens()).containsExactly("sub", "obj", "ctx");
        assertThat(model.policyDefinition()).isEqualTo("p = sub, obj, rule, eft");
        assertThat(model.policyTokens()).containsExactly("sub", "obj", "rule", "eft");
        assertThat(model.roleDefinition()).isEqualTo("g = _, _");
        assertThat(model.roleTokens()).containsExactly("_", "_");
        assertThat(model.policyEffect()).isEqualTo("some(where (p.eft == allow)) && !some(where (p.eft == deny))");
        assertThat(model.matchers())
                .isEqualTo("g(r.sub, p.sub) && permMatch(r.obj, p.obj) && (p.rule == \"no_rule\" || evalRule(p.rule, r.ctx))");
        assertThat(model.functions())
                .extracting(ModelInfoVO.FunctionInfo::name)
                .containsExactly("permMatch", "evalRule");
        assertThat(model.functions())
                .allSatisfy(f -> {
                    assertThat(f.argHint()).contains(f.name() + "(");
                    assertThat(f.description()).isNotBlank();
                });
    }

    @Test
    void unknownSection_ignored() {
        String text = realModelText() + "\n[bogus]\nx = y, z\n";
        ModelInfoVO model = ModelInfoParser.parse(text);
        assertThat(model.policyTokens()).containsExactly("sub", "obj", "rule", "eft");
        assertThat(model.matchers()).startsWith("g(r.sub, p.sub)");
    }

    @Test
    void commentsAndBlankLines_skipped() {
        String text = """
                # 注释行

                [request_definition]
                r = sub, obj, ctx
                # 行间注释
                [policy_definition]
                p = sub, obj, rule, eft
                [policy_effect]
                e = some(where (p.eft == allow))
                [matchers]
                m = true
                """;
        ModelInfoVO model = ModelInfoParser.parse(text);
        assertThat(model.requestTokens()).containsExactly("sub", "obj", "ctx");
        assertThat(model.roleDefinition()).isNull();
        assertThat(model.roleTokens()).isEmpty();
    }

    @Test
    void duplicatedKey_firstWins() {
        String text = """
                [request_definition]
                r = sub, obj
                r = a, b
                [policy_definition]
                p = sub, obj, rule, eft
                [policy_effect]
                e = e1
                [matchers]
                m = m1
                """;
        assertThat(ModelInfoParser.parse(text).requestDefinition()).isEqualTo("r = sub, obj");
    }

    @Test
    void missingRequiredSection_failClosed() {
        String noPolicyDef = """
                [request_definition]
                r = sub, obj, ctx
                [policy_effect]
                e = some(where (p.eft == allow))
                [matchers]
                m = true
                """;
        assertThatThrownBy(() -> ModelInfoParser.parse(noPolicyDef))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("policy_definition");

        assertThatThrownBy(() -> ModelInfoParser.parse(""))
                .isInstanceOf(IllegalStateException.class);

        String noMatchers = """
                [request_definition]
                r = sub, obj
                [policy_definition]
                p = sub, obj, rule, eft
                [policy_effect]
                e = e1
                """;
        assertThatThrownBy(() -> ModelInfoParser.parse(noMatchers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("matchers");
    }

    @Test
    void tokens_trimmedAndEmptyDropped() {
        String text = """
                [request_definition]
                r =  sub ,obj ,ctx
                [policy_definition]
                p = sub,  obj,rule,eft
                [policy_effect]
                e = e1
                [matchers]
                m = m1
                """;
        assertThat(ModelInfoParser.parse(text).policyTokens())
                .containsExactlyElementsOf(List.of("sub", "obj", "rule", "eft"));
    }
}
