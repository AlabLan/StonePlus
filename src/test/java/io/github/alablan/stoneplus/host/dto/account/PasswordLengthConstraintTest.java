package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.AccountType;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 密码长度约束测试 — 锁定「<strong>只限上限, 不设下限</strong>」这一意图.
 * <p>
 * 为什么没有下限: 这是<b>目标机器上既有的登录口令</b>, 长度由那台机器决定, 平台只负责
 * 录入, 不应施加自己的强度策略 (真实环境存在不足 8 位的口令; 历史版本曾用
 * {@code @Size(min = 8)}, 导致这类口令只能靠 Excel 导入录入, 手动创建被 400 拒绝).
 * 只保留 128 上限防异常输入。
 * <p>
 * 空值判定分两层, 本测试把分层事实一并断言下来:
 * <ul>
 *   <li>创建 / 快速创建 / 重置密码: 口令必填, 由 DTO 的 {@code @NotBlank} 拒绝;</li>
 *   <li>更新账号: 口令可选 (null = 不改), DTO 层放行空串 / 纯空白, 由
 *       {@code HostCredentialService.encrypt} 收口点拒绝 (HOST_ACCOUNT_PASSWORD_BLANK)。</li>
 * </ul>
 * 纯单元测试, 只起 Bean Validation, 不启 Spring。
 *
 * @author Yanglf
 */
class PasswordLengthConstraintTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void initValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static boolean passes(Object dto) {
        return validator.validate(dto).isEmpty();
    }

    @ParameterizedTest(name = "[{0}] 短口令必须可录入")
    @ValueSource(strings = {"a", "ab", "abc", "1234567"})
    @DisplayName("不足 8 位的口令: 四个入口一律放行 (下限已移除)")
    void shortPasswordAccepted(String shortPwd) {
        assertThat(passes(new HostAccountCreateRequest("root", shortPwd, AccountType.ROOT)))
                .as("创建: 短口令必须能录入").isTrue();
        assertThat(passes(new QuickAccountCreateRequest("10.0.0.1", "root", shortPwd, AccountType.ROOT, null)))
                .as("快速创建: 短口令必须能录入").isTrue();
        assertThat(passes(new AccountPasswordRequest(shortPwd)))
                .as("重置密码: 短口令必须能录入").isTrue();
        assertThat(passes(new HostAccountUpdateRequest(shortPwd, null, null, null)))
                .as("更新账号: 短口令必须能录入").isTrue();
    }

    @Test
    @DisplayName("上限仍在: 128 通过, 129 拒绝 (防异常输入)")
    void maxLengthStillEnforced() {
        String ok = "x".repeat(128);
        String tooLong = "x".repeat(129);

        assertThat(passes(new HostAccountCreateRequest("root", ok, AccountType.ROOT))).isTrue();
        assertThat(passes(new HostAccountCreateRequest("root", tooLong, AccountType.ROOT))).isFalse();
        assertThat(passes(new QuickAccountCreateRequest("10.0.0.1", "root", tooLong, AccountType.ROOT, null))).isFalse();
        assertThat(passes(new AccountPasswordRequest(tooLong))).isFalse();
        assertThat(passes(new HostAccountUpdateRequest(tooLong, null, null, null))).isFalse();
    }

    // ==================== 报错文案: 必须是中文 ====================

    @Test
    @DisplayName("超长报错是中文 — 不得落到 Bean Validation 默认英文 size must be between 0 and 128")
    void maxLengthMessageIsChinese() {
        Set<ConstraintViolation<HostAccountCreateRequest>> violations = validator.validate(
                new HostAccountCreateRequest("root", "x".repeat(129), AccountType.ROOT));

        assertThat(violations).isNotEmpty();
        assertThat(violations).extracting(ConstraintViolation::getMessage)
                .contains("密码长度不能超过 128 个字符");
    }

    @Test
    @DisplayName("空值报错是中文 — 且与 Service 侧 30_013 同文案 (两层拦下看到同一句话)")
    void blankMessageIsChineseAndMatchesServiceCode() {
        Set<ConstraintViolation<HostAccountCreateRequest>> create =
                validator.validate(new HostAccountCreateRequest("root", "", AccountType.ROOT));
        assertThat(create).extracting(ConstraintViolation::getMessage)
                .contains("密码不能为空或仅含空白字符");

        Set<ConstraintViolation<AccountPasswordRequest>> reset =
                validator.validate(new AccountPasswordRequest("   "));
        assertThat(reset).extracting(ConstraintViolation::getMessage)
                .contains("密码不能为空或仅含空白字符");
    }

    @Test
    @DisplayName("必填仍在: 创建/快速创建/重置密码 的 null 与纯空白被 @NotBlank 拒绝")
    void requiredStillEnforcedOnMandatoryEntries() {
        assertThat(passes(new HostAccountCreateRequest("root", null, AccountType.ROOT))).isFalse();
        assertThat(passes(new HostAccountCreateRequest("root", "   ", AccountType.ROOT))).isFalse();
        assertThat(passes(new QuickAccountCreateRequest("10.0.0.1", "root", null, AccountType.ROOT, null))).isFalse();
        assertThat(passes(new AccountPasswordRequest(null))).isFalse();
        assertThat(passes(new AccountPasswordRequest("   "))).isFalse();
    }

    @Test
    @DisplayName("更新账号的 password 可选: null 放行 (= 不改密码)")
    void updatePasswordOptional() {
        assertThat(passes(new HostAccountUpdateRequest(null, null, null, null)))
                .as("null = 本次不改密码, 必须放行").isTrue();
    }

    @Test
    @DisplayName("更新账号的空串/纯空白延后到 Service 拒绝 — 这是分层事实, 不是遗漏")
    void updateBlankDeferredToServiceChokePoint() {
        // 更新入口的 password 是可选的, @NotBlank 无法表达"要么 null 要么有值"
        // (它会把"不改"的 null 也拒掉). 该判定落在 HostCredentialService.encrypt:
        // 规范化后为空即抛 HOST_ACCOUNT_PASSWORD_BLANK. 详见 HostCredentialServiceTest.
        assertThat(passes(new HostAccountUpdateRequest("", null, null, null)))
                .as("DTO 层放行, 由 Service 收口点拒绝").isTrue();
        assertThat(passes(new HostAccountUpdateRequest("   ", null, null, null)))
                .as("DTO 层放行, 由 Service 收口点拒绝").isTrue();
    }
}
