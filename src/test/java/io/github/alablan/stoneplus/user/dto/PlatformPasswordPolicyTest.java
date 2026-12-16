package io.github.alablan.stoneplus.user.dto;

import io.github.alablan.stoneplus.user.dto.admin.UpdateUserRequest;
import io.github.alablan.stoneplus.user.dto.auth.ChangePasswordRequest;
import io.github.alablan.stoneplus.user.dto.auth.RegisterRequest;
import jakarta.validation.constraints.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.regex.PatternSyntaxException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 平台账号密码白名单回归测试 (注册 / 改密 / 管理员重置 三处共用同一正则).
 * <p>
 * 背景: 原白名单 {@code [A-Za-z\d!@#$%^&*]} 不含短横线, 密码管理器生成的
 * {@code 4JZHbj-cE30-GzmEgypGFw} 在注册时被误报"密码强度不足"。修复后白名单
 * 追加 {@code - _ +}。本测试用反射直接读三个 record 的 {@link Pattern#regexp()},
 * 保证三处口径永不漂移, 并用真实弱口令固化拒绝语义。
 * <p>
 * 纯 JUnit5: 不启 Spring context、不连 DB、不需要 validator 实例。
 * <p>
 * {@code ChangePasswordRequest} 的密码组件名是 {@code newPassword}, 其余两个是
 * {@code password}; record 组件注解会传播到同名 FIELD, 故按字段名反射即可。
 */
class PlatformPasswordPolicyTest {

    /** 事故现场的密码管理器生成密码 (含短横线) —— 必须通过。 */
    private static final String INCIDENT_PASSWORD = "4JZHbj-cE30-GzmEgypGFw";

    /** 8 位下界 (恰好 8) —— 必须通过。 */
    private static final String MIN_LENGTH_PASSWORD = "Abcdefg1";

    /** 32 位上界 (恰好 32) —— 必须通过。 */
    private static final String MAX_LENGTH_PASSWORD = "Abcdefg1" + "y".repeat(24);

    /** 7 位 (低于下界) —— 必须拒绝。 */
    private static final String TOO_SHORT_PASSWORD = "abcdef1";

    /** 33 位 (超过上界) —— 必须拒绝。 */
    private static final String TOO_LONG_PASSWORD = "Abcdefg1" + "x".repeat(25);

    // ------------------------------------------------------------------ 口径一致性

    @Test
    void threeDtosShareSamePasswordRegexp() {
        String register = regexpOf(RegisterRequest.class, "password");
        String change = regexpOf(ChangePasswordRequest.class, "newPassword");
        String update = regexpOf(UpdateUserRequest.class, "password");

        // 三方漂移防线: 注册 / 改密 / 管理员重置 必须逐字符一致
        assertThat(change)
                .as("ChangePasswordRequest.newPassword 正则与 RegisterRequest.password 漂移")
                .isEqualTo(register);
        assertThat(update)
                .as("UpdateUserRequest.password 正则与 RegisterRequest.password 漂移")
                .isEqualTo(register);
    }

    /** 三处共用正则都能被 JDK 编译 (防止手改时漏转义). */
    @Test
    void regexpCompilesForAllThreeDtos() {
        // 注意: 本类顶部 import 的是 jakarta.validation.constraints.Pattern (注解),
        // 编译正则必须写全限定名 java.util.regex.Pattern, 否则 "找不到符号 compile".
        assertThatCode(() -> java.util.regex.Pattern.compile(regexpOf(RegisterRequest.class, "password")))
                .doesNotThrowAnyException();
        assertThatCode(() -> java.util.regex.Pattern.compile(regexpOf(ChangePasswordRequest.class, "newPassword")))
                .doesNotThrowAnyException();
        assertThatCode(() -> java.util.regex.Pattern.compile(regexpOf(UpdateUserRequest.class, "password")))
                .doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------ 通过用例

    @Test
    void acceptsIncidentPasswordFromPasswordManager() {
        // 回归锚点: 修复前此密码被误拒
        assertAccepted(INCIDENT_PASSWORD);
    }

    @ParameterizedTest(name = "应通过: [{0}]")
    @ValueSource(strings = {
            INCIDENT_PASSWORD,      // 密码管理器生成, 含短横线
            "aB3_-+x9Zz!",          // 新增白名单 - _ + 全出现
            MIN_LENGTH_PASSWORD,    // 8 位下界
            "Abcdefg1yyyyyyyyyyyyyyyyyyyyyyyy", // 32 位上界
            "Ab1!@#$%^&*_+-",       // 特殊字符全集
            "Zz9-_-_-_-"            // 短横线密集
    })
    void acceptsStrongPasswords(String password) {
        assertAccepted(password);
    }

    // ------------------------------------------------------------------ 拒绝用例

    @ParameterizedTest(name = "应拒绝: [{0}]")
    @ValueSource(strings = {
            "NoDigits!",            // 缺数字
            "1234567!",             // 缺字母
            "abc 12345",            // 含空格
            "abc#12 345",           // 含空格 (中途)
            TOO_SHORT_PASSWORD,     // 7 位, 过短
            "Abcdefg~1",            // 白名单外字符 ~
            "Abcdefg1/"             // 白名单外字符 /
    })
    void rejectsWeakPasswords(String password) {
        assertRejected(password);
    }

    @Test
    void rejectsTooLongPassword() {
        assertThat(TOO_LONG_PASSWORD).hasSize(33);
        assertRejected(TOO_LONG_PASSWORD);
    }

    @Test
    void boundaryLengthsAreInclusive() {
        assertThat(MIN_LENGTH_PASSWORD).hasSize(8);
        assertThat(MAX_LENGTH_PASSWORD).hasSize(32);
        assertAccepted(MIN_LENGTH_PASSWORD);
        assertAccepted(MAX_LENGTH_PASSWORD);
        assertRejected(TOO_SHORT_PASSWORD);
        assertRejected(TOO_LONG_PASSWORD);
    }

    // ------------------------------------------------------------------ 工具方法

    private static void assertAccepted(String password) {
        assertThat(compiled().matcher(password).matches())
                .as("密码 [%s] 应通过平台密码白名单", password)
                .isTrue();
    }

    private static void assertRejected(String password) {
        assertThat(compiled().matcher(password).matches())
                .as("密码 [%s] 应被平台密码白名单拒绝", password)
                .isFalse();
    }

    /** 三个 DTO 已断言一致, 任取其一编译. */
    private static java.util.regex.Pattern compiled() {
        return java.util.regex.Pattern.compile(regexpOf(RegisterRequest.class, "password"));
    }

    private static String regexpOf(Class<?> dto, String fieldName) {
        Field field;
        try {
            field = dto.getDeclaredField(fieldName);
        } catch (NoSuchFieldException e) {
            throw new AssertionError(dto.getSimpleName() + " 上找不到字段 " + fieldName, e);
        }
        Pattern pattern = field.getAnnotation(Pattern.class);
        assertThat(pattern)
                .as("%s#%s 缺 @Pattern 注解 (record 组件注解应已传播到 FIELD)", dto.getSimpleName(), fieldName)
                .isNotNull();
        try {
            java.util.regex.Pattern.compile(pattern.regexp());
        } catch (PatternSyntaxException e) {
            throw new AssertionError(
                    dto.getSimpleName() + "#" + fieldName + " 的 @Pattern.regexp 无法编译: " + pattern.regexp(), e);
        }
        return pattern.regexp();
    }
}
