package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.ops.changepassword.PasswordGeneratorService;
import io.github.alablan.stoneplus.host.ops.changepassword.PasswordPolicy;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 密码生成器单元测试 — 核心是「生成必过校验」(SPEC §1.5「出场自校验」).
 * <p>
 * 这条不变量存在的意义: 生成器与策略一旦漂移, "一键生成"会变成"一键产出 N 个 400",
 * 批量场景下整批报废. 因此这里用大样本量反复验证, 而不是抽查一个.
 */
class PasswordGeneratorServiceTest {

    private final PasswordGeneratorService generator = new PasswordGeneratorService();

    @Test
    void generatedPasswords_allSatisfyPolicy() {
        List<String> passwords = generator.generate(200);
        assertThat(passwords).hasSize(200);
        for (String p : passwords) {
            assertThat(PasswordPolicy.validate(p))
                    .as("生成的密码必须过策略: %s", p)
                    .isNull();
        }
    }

    @Test
    void generatedPasswords_excludeAmbiguousChars() {
        Set<Character> ambiguous = new HashSet<>();
        for (char c : PasswordPolicy.AMBIGUOUS_CHARS.toCharArray()) {
            ambiguous.add(c);
        }
        for (String p : generator.generate(200)) {
            for (char c : p.toCharArray()) {
                assertThat(ambiguous)
                        .as("生成器不应产出易混字符 (人工抄写核对成本): %s 出现在 %s", c, p)
                        .doesNotContain(c);
            }
        }
    }

    @Test
    void generatedPasswords_neverContainColon() {
        for (String p : generator.generate(200)) {
            assertThat(p).doesNotContain(":");
        }
    }

    @Test
    void generatedPasswords_lengthIsMinPlusFour() {
        // 生成规则 = 策略下限 + 4 (跟随策略变动, 不写死数字); 下限放宽到 6 后为 10
        for (String p : generator.generate(50)) {
            assertThat(p).hasSize(PasswordPolicy.MIN_LENGTH + 4);
        }
    }

    @Test
    void generatedPasswords_areDistinct() {
        List<String> passwords = generator.generate(300);
        assertThat(new HashSet<>(passwords)).hasSize(300);
    }

    @Test
    void countBoundaries_nullLikeOne_andNonPositiveBecomesOne_cappedAt500() {
        assertThat(generator.generate(0)).hasSize(1);
        assertThat(generator.generate(-5)).hasSize(1);
        assertThat(generator.generate(1)).hasSize(1);
        assertThat(generator.generate(1000)).hasSize(500);
    }
}
