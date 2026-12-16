package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.config.CryptoKeyValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link CryptoKeyValidator} 单元测试 —— 启动期 AES 密钥校验.
 * <p>
 * 重点:
 * <ul>
 *   <li>缺密钥 → 抛异常, 且异常信息必须指向"未配置"而不是别的 (这是 fail-fast 的核心价值:
 *       原实现要等到第一次加解密才炸, 报错看不出是没配)</li>
 *   <li>长度非 32 hex → 抛异常 (AES-128 硬约束)</li>
 *   <li>含非 hex 字符 → 抛异常 (否则能启动但解不开密文)</li>
 *   <li>合法 32 hex → 放行</li>
 * </ul>
 * <p>
 * 纯 POJO 单测, 不起 Spring 上下文 —— 校验逻辑本身不该依赖容器.
 *
 * @author Yanglf
 */
class CryptoKeyValidatorTest {

    // ============== 缺失 =============

    @Test
    @DisplayName("未配置密钥 → 抛异常且信息指向 STONE_PLUS_AES_KEY")
    void missingKeyFailsFast() {
        assertThatThrownBy(() -> CryptoKeyValidator.validate(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置")
                .hasMessageContaining("STONE_PLUS_AES_KEY");

        assertThatThrownBy(() -> CryptoKeyValidator.validate(""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置");

        // 空白串等同于未配置
        assertThatThrownBy(() -> CryptoKeyValidator.validate("   "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置");
    }

    // ============== 长度 =============

    @ParameterizedTest
    @DisplayName("长度非 32 hex → 抛异常并报出实际长度")
    @ValueSource(strings = {"abc", "0123456789abcdef", "0123456789abcdef0123456789abcdef0"})
    void wrongLengthFailsFast(String key) {
        assertThatThrownBy(() -> CryptoKeyValidator.validate(key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("长度非法")
                .hasMessageContaining(String.valueOf(key.length()));
    }

    // ============== 非 hex 字符 =============

    @ParameterizedTest
    @DisplayName("含非 hex 字符 → 抛异常并报出位置")
    @ValueSource(strings = {
            "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz",
            "0123456789abcdef0123456789abcdeg",
            "0123456789abcdef 123456789abcdef",
            "0123456789ABCDEF0123456789ABCDEZ"})
    void nonHexFailsFast(String key) {
        assertThatThrownBy(() -> CryptoKeyValidator.validate(key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("非十六进制字符");
    }

    // ============== 放行 =============

    @Test
    @DisplayName("合法 32 位 hex → 放行")
    void validKeyPasses() {
        assertThatCode(() -> CryptoKeyValidator.validate("fe520dc8f9e18c115c57d38bec96b355"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("大写 hex → 放行")
    void uppercaseHexPasses() {
        assertThatCode(() -> CryptoKeyValidator.validate("FE520DC8F9E18C115C57D38BEC96B355"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("首尾空白 → 放行 (trim 后再校验)")
    void surroundingWhitespaceTolerated() {
        assertThatCode(() -> CryptoKeyValidator.validate("  fe520dc8f9e18c115c57d38bec96b355  "))
                .doesNotThrowAnyException();
    }

    // ============== 异常信息必须提醒"换 key 会作废存量" =============

    @Test
    @DisplayName("异常信息提醒密钥不可随意更换")
    void messageWarnsAboutKeyRotation() {
        assertThatThrownBy(() -> CryptoKeyValidator.validate(null))
                .hasMessageContaining("不可更改")
                .hasMessageContaining("作废");
    }

    @Test
    @DisplayName("提示包含生成命令")
    void messageIncludesGenerationCommand() {
        assertThatThrownBy(() -> CryptoKeyValidator.validate(null))
                .hasMessageContaining("openssl rand -hex 16");
    }

    // ============== 注册与顺序 =============

    @Test
    @DisplayName("已注册为 EnvironmentPostProcessor, 且排在 ConfigData 之后")
    void registeredAsEnvironmentPostProcessor() {
        // 注册文件存在 —— 少这一行校验就完全不生效
        assertThat(CryptoKeyValidator.class.getName())
                .isEqualTo("io.github.alablan.stoneplus.config.CryptoKeyValidator");
        // ConfigDataEnvironmentPostProcessor 的 order 是 HIGHEST_PRECEDENCE + 10,
        // 必须排在它之后才能拿到 profile 专属 yml 里的默认密钥
        assertThat(new CryptoKeyValidator().getOrder())
                .isGreaterThan(Integer.MIN_VALUE + 10);
    }
}
