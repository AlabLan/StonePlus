package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.common.util.CryptoUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link CryptoUtils} AES-128-CBC 加解密 roundtrip 单元测试.
 * <p>
 * 覆盖:
 * <ul>
 *   <li>基本 roundtrip</li>
 *   <li>空 / null / Unicode / 31 字节 (PKCS5 边界)</li>
 *   <li>不同 key 解密 → IllegalStateException</li>
 *   <li>null 输入透传 null</li>
 * </ul>
 *
 * @author Yanglf
 */
class CryptoUtilsTest {

    /** 测试用 16 字节 key (hex = 32 字符) */
    private static final String TEST_KEY = "fe520dc8f9e18c115c57d38bec96b355";

    @Test
    @DisplayName("基本 roundtrip")
    void basicRoundtrip() {
        String plain = "hello world";
        String encrypted = CryptoUtils.aesEncrypt(plain, TEST_KEY);
        String decrypted = CryptoUtils.aesDecrypt(encrypted, TEST_KEY);

        assertThat(decrypted).isEqualTo(plain);
    }

    @Test
    @DisplayName("明文 -> 密文 -> 密文 != 明文 (且密文是 base64)")
    void encryptionProducesDifferentCipherText() {
        String plain = "secret";
        String encrypted = CryptoUtils.aesEncrypt(plain, TEST_KEY);

        assertThat(encrypted).isNotEqualTo(plain);
        // AES 输出 base64, 不含 "secret"
        assertThat(encrypted).doesNotContain(plain);
    }

    @Test
    @DisplayName("空字符串 roundtrip")
    void emptyStringRoundtrip() {
        String encrypted = CryptoUtils.aesEncrypt("", TEST_KEY);
        String decrypted = CryptoUtils.aesDecrypt(encrypted, TEST_KEY);

        assertThat(decrypted).isEmpty();
    }

    @Test
    @DisplayName("null 明文 -> null 密文 (不抛错)")
    void nullPlainReturnsNull() {
        assertThat(CryptoUtils.aesEncrypt(null, TEST_KEY)).isNull();
        assertThat(CryptoUtils.aesDecrypt(null, TEST_KEY)).isNull();
    }

    @ParameterizedTest(name = "roundtrip [{0}]")
    @ValueSource(strings = {
            "a",                                              // 1 字节
            "1234567890123456789012345678901",                // 31 字节 (PKCS5 边界)
            "12345678901234567890123456789012",               // 32 字节 (PKCS5 完整块)
            "中文密码_123ABC!@#$%^&*()",                      // 中文 + 特殊字符
            "{\"json\":\"value\",\"nested\":{\"k\":\"v\"}}",   // JSON-like
            "very long password with lots of characters to test AES padding behavior in production environments with realistic data sizes"  // 长字符串
    })
    @DisplayName("多种长度 / 字符 roundtrip")
    void variousLengthsRoundtrip(String plain) {
        String encrypted = CryptoUtils.aesEncrypt(plain, TEST_KEY);
        String decrypted = CryptoUtils.aesDecrypt(encrypted, TEST_KEY);

        assertThat(decrypted).isEqualTo(plain);
    }

    @Test
    @DisplayName("Unicode (中文 100 字符) roundtrip")
    void unicodeRoundtrip() {
        String plain = "中文密码".repeat(25);  // 4 字符 × 25 = 100 字符
        String encrypted = CryptoUtils.aesEncrypt(plain, TEST_KEY);
        String decrypted = CryptoUtils.aesDecrypt(encrypted, TEST_KEY);

        assertThat(decrypted).isEqualTo(plain);
        // 确认是 UTF-8 编码 (字节数 = 字符数 * 3)
        assertThat(plain.getBytes(StandardCharsets.UTF_8)).hasSize(300);
    }

    @Test
    @DisplayName("不同 key 解密同一密文 -> IllegalStateException")
    void wrongKeyThrows() {
        String plain = "secret";
        String encrypted = CryptoUtils.aesEncrypt(plain, TEST_KEY);

        String otherKey = "00000000000000000000000000000000";
        assertThatThrownBy(() -> CryptoUtils.aesDecrypt(encrypted, otherKey))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AES decrypt failed");
    }

    @Test
    @DisplayName("相同明文 + 相同 key 两次加密 -> 密文相同 (CBC 模式 + 固定 IV)")
    void deterministicEncryption() {
        // 注释: AES/CBC + 固定 IV (= key) 决定同明文同 key 永远同密文
        // 这不是 bug, 是 CryptoUtils 的设计 (简化, 不需要 IV 存储)
        // 业务上 host_account.password 走 CryptoUtils, 同密码轮换后密文会变
        // (因为传入的 plain 变了, 不是因为 IV 随机)
        String plain = "secret";
        String c1 = CryptoUtils.aesEncrypt(plain, TEST_KEY);
        String c2 = CryptoUtils.aesEncrypt(plain, TEST_KEY);

        assertThat(c1).isEqualTo(c2);
    }

    @Test
    @DisplayName("非 hex key (含非法字符) -> IllegalStateException (而不是 NumberFormatException)")
    void invalidKeyHexThrows() {
        assertThatThrownBy(() -> CryptoUtils.aesEncrypt("plain", "not-hex-zzz"))
                .isInstanceOf(IllegalStateException.class);
    }
}
