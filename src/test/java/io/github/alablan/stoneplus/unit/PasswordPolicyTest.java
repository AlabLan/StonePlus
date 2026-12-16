package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.ops.changepassword.PasswordPolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 主机侧改密密码策略单元测试 (SPEC_CHANGE_PASSWORD §1.5 / §8).
 * <p>
 * 锁定三件事: ① 五项规则各自可判 ② {@code normalize} 与平台侧
 * {@code HostCredentialService.encrypt} 的去空白口径一致 (两边不一致会让
 * "平台查到的密码"永远登不上主机) ③ {@code describe()} 与 {@code validate()} 同源.
 */
class PasswordPolicyTest {

    @Test
    void validPassword_passes() {
        assertThat(PasswordPolicy.validate("Abcdef1234!x")).isNull();
    }

    @Test
    void tooShort_rejected() {
        assertThat(PasswordPolicy.validate("Ab1!x")).contains("至少 6 位");
    }

    @Test
    void minLengthBoundary_sixCharsWithThreeClasses_passes() {
        // 2026-09-17 放宽: 下限 12 → 6, 6 位 + 大小写数字齐即可
        assertThat(PasswordPolicy.validate("Abc123")).isNull();
    }

    @Test
    void tooLong_rejected() {
        String pwd = "Aa1!" + "x".repeat(PasswordPolicy.MAX_LENGTH);
        assertThat(PasswordPolicy.validate(pwd)).contains("最多 64 位");
    }

    @Test
    void emptyOrNull_rejected() {
        assertThat(PasswordPolicy.validate(null)).isEqualTo("密码不能为空");
        assertThat(PasswordPolicy.validate("")).isEqualTo("密码不能为空");
    }

    @Test
    void colonRejected_becauseOfStdinProtocol() {
        // chpasswd 的 stdin 是 user:password, 冒号会让用户名/密码边界错位
        assertThat(PasswordPolicy.validate("Abcdef1234:!")).contains("冒号");
    }

    @Test
    void controlCharsRejected() {
        assertThat(PasswordPolicy.validate("Abcdef1234!\n")).contains("换行或控制字符");
        assertThat(PasswordPolicy.validate("Abcdef123\t4!")).contains("换行或控制字符");
    }

    @Test
    void eachCharacterClassRequired() {
        assertThat(PasswordPolicy.validate("abcdefghijk1!")).contains("大写字母");
        assertThat(PasswordPolicy.validate("ABCDEFGHIJK1!")).contains("小写字母");
        assertThat(PasswordPolicy.validate("Abcdefghijk!")).contains("数字");
    }

    @Test
    void symbolOptional_noSymbolStillPasses() {
        // 2026-09-17 放宽: 符号从"各 ≥1"改为可选 —— 大小写数字齐即可, 有没有符号都行
        assertThat(PasswordPolicy.validate("Abcdef1234")).isNull();
        assertThat(PasswordPolicy.validate("Abc123")).isNull();
    }

    @Test
    void normalize_stripsEveryKindOfBlankChar() {
        // 与 HostCredentialService.encrypt 的 isWhitespace || isSpaceChar 并集同款:
        // 普通空格 / 全角空格 U+3000 / NBSP U+00A0 都要去
        assertThat(PasswordPolicy.normalize(" Abcdef1234!x ")).isEqualTo("Abcdef1234!x");
        assertThat(PasswordPolicy.normalize("\u3000Abcdef1234!x\u3000")).isEqualTo("Abcdef1234!x");
        assertThat(PasswordPolicy.normalize("\u00A0Abcdef1234!x\u00A0")).isEqualTo("Abcdef1234!x");
        assertThat(PasswordPolicy.normalize(null)).isNull();
    }

    @Test
    void normalize_keepsInnerBlank() {
        // 内部空白是密码的一部分, 不能动 —— 否则用户设的密码被平台悄悄改了
        assertThat(PasswordPolicy.normalize("Abc def1234!x")).isEqualTo("Abc def1234!x");
    }

    @Test
    void normalizeThenValidate_blankOnlyBecomesEmpty() {
        assertThat(PasswordPolicy.validate(PasswordPolicy.normalize("   "))).isEqualTo("密码不能为空");
    }

    @Test
    void describe_mentionsEveryHardRule() {
        String d = PasswordPolicy.describe();
        assertThat(d).contains("6-64").contains("冒号");
        // 符号已放宽为可选: 描述里不得再出现"符号"要求 (与 validate 同源)
        assertThat(d).doesNotContain("符号");
    }
}
