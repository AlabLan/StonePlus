package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.CryptoUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HostCredentialService#encrypt} 密码输入规范化 + 非空校验单元测试.
 * <p>
 * {@code encrypt} 是密码落库的唯一收口点 —— 手动创建 / 快速创建 / 更新账号 /
 * 重置密码 / Excel 批量导入五条写入路径全部经由它。本测试锁定两件事:
 * <ol>
 *   <li><strong>去首尾空白</strong>, 且比 {@code trim()} 更宽: 覆盖全角空格 U+3000
 *       与 NBSP U+00A0 —— 防再出现"同一份密码在导入与手动创建两条链路上结果不同"
 *       的历史问题 (导入 trim、手动不 trim), 也防中文输入法粘贴带入的全角空格漏网。</li>
 *   <li><strong>规范化后为空必须拒绝</strong> —— 不能被静默加密成"空密码"落库
 *       ({@code CryptoUtils.aesEncrypt("")} 实测会正常返回密文而不报错)。</li>
 * </ol>
 * 纯单元测试, 不启 Spring: 直接构造 {@link HostCredentialService} 并注入测试密钥;
 * {@code accountMapper} 仅被查询类方法使用, {@code encrypt} 路径不触碰。
 *
 * @author Yanglf
 */
class HostCredentialServiceTest {

    /** 测试用 16 字节 key (hex = 32 字符), 与 CryptoUtilsTest 保持一致 */
    private static final String TEST_KEY = "fe520dc8f9e18c115c57d38bec96b355";

    /** 全角空格 (U+3000) —— 中文输入法常见, {@code String.trim()} 去不掉 */
    private static final String IDEOGRAPHIC_SPACE = "\u3000";

    /** 不换行空格 NBSP (U+00A0) —— {@code trim()} 与 {@code strip()} 都去不掉 */
    private static final String NBSP = "\u00A0";

    private HostCredentialService service;

    @BeforeEach
    void setUp() {
        StonePlusProperties props = new StonePlusProperties();
        props.getCrypto().setAesKey(TEST_KEY);
        service = new HostCredentialService(null, props);
    }

    /** 走完整"加密 → 解密"链路, 返回实际落库后能被读回的明文 */
    private String storedPlaintext(String raw) {
        return service.decrypt(service.encrypt(raw));
    }

    // ==================== 去首尾空白 ====================

    @Test
    @DisplayName("去首尾空格 — 四条写入路径共用的规范化点")
    void trimsLeadingAndTrailingSpaces() {
        assertThat(storedPlaintext("  plainSecret123  ")).isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("去制表符与换行 (多行粘贴 / 表格复制场景)")
    void trimsTabsAndNewlines() {
        assertThat(storedPlaintext("\tplainSecret123\n")).isEqualTo("plainSecret123");
        assertThat(storedPlaintext("\r\nplainSecret123\r\n")).isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("去全角空格 U+3000 — trim() 覆盖不到, 中文场景必测")
    void trimsIdeographicSpace() {
        assertThat(storedPlaintext(IDEOGRAPHIC_SPACE + "plainSecret123" + IDEOGRAPHIC_SPACE))
                .isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("去 NBSP U+00A0 — trim() 与 strip() 都覆盖不到")
    void trimsNbsp() {
        assertThat(storedPlaintext(NBSP + "plainSecret123" + NBSP))
                .isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("混合多种空白一并去除")
    void trimsMixedBlankKinds() {
        String messy = " \t" + IDEOGRAPHIC_SPACE + NBSP + "plainSecret123"
                + NBSP + IDEOGRAPHIC_SPACE + "\n ";
        assertThat(storedPlaintext(messy)).isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("带空白与不带空白落库结果一致 — 锁定两条链路同源")
    void paddedAndBarePasswordYieldSameStoredSecret() {
        String expected = storedPlaintext("plainSecret123");
        assertThat(storedPlaintext("  plainSecret123  ")).isEqualTo(expected);
        assertThat(storedPlaintext("\tplainSecret123")).isEqualTo(expected);
        assertThat(storedPlaintext(IDEOGRAPHIC_SPACE + "plainSecret123")).isEqualTo(expected);
        assertThat(storedPlaintext("plainSecret123" + NBSP)).isEqualTo(expected);
    }

    @Test
    @DisplayName("内部空白是密码的一部分, 不得改动 (含全角空格与 NBSP)")
    void interiorWhitespaceIsPreserved() {
        assertThat(storedPlaintext("  my secret pwd  ")).isEqualTo("my secret pwd");
        assertThat(storedPlaintext("my" + IDEOGRAPHIC_SPACE + "pwd")).isEqualTo("my" + IDEOGRAPHIC_SPACE + "pwd");
        assertThat(storedPlaintext("my" + NBSP + "pwd")).isEqualTo("my" + NBSP + "pwd");
    }

    // ==================== null 与非空校验 ====================

    @Test
    @DisplayName("null 原样透传 — 表示『没有密码』, 更新账号依赖它表达『本次不改』")
    void nullPassesThrough() {
        assertThat(service.encrypt(null)).isNull();
    }

    @ParameterizedTest(name = "[{0}] 规范化后为空 → 拒绝")
    @ValueSource(strings = {"", "   ", "\t\n", "\r\n", IDEOGRAPHIC_SPACE, IDEOGRAPHIC_SPACE + IDEOGRAPHIC_SPACE, NBSP})
    @DisplayName("空串 / 纯空白 (含全角空格与 NBSP) 一律拒绝, 不得静默落库空密码")
    void rejectsBlankAfterNormalization(String blank) {
        assertThatThrownBy(() -> service.encrypt(blank))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ResultCode.HOST_ACCOUNT_PASSWORD_BLANK.getCode());
    }

    @Test
    @DisplayName("被拒绝时不产生任何密文 (异常先于加密)")
    void rejectionHappensBeforeEncryption() {
        assertThatThrownBy(() -> service.encrypt("   "))
                .isInstanceOf(BusinessException.class);
        // 同值再次调用依旧拒绝 —— 不存在"第一次静默存了空密码"的路径
        assertThatThrownBy(() -> service.encrypt("   "))
                .isInstanceOf(BusinessException.class);
    }

    // ==================== decrypt 不受影响 ====================

    @Test
    @DisplayName("decrypt 是纯反向, 不参与规范化")
    void decryptDoesNotNormalize() {
        // 直接构造一份含首尾空格的密文, 模拟规范化引入前的存量数据 —— 解密必须原样返回,
        // 否则"查看密码"会把库里的真实值显示错, 反而更难排查
        String legacyCipher = CryptoUtils.aesEncrypt("  legacyPwd  ", TEST_KEY);
        assertThat(service.decrypt(legacyCipher)).isEqualTo("  legacyPwd  ");
    }

    @Test
    @DisplayName("规范化后仍能正常 roundtrip (规范化不破坏加密)")
    void roundtripAfterNormalization() {
        String encrypted = service.encrypt("  plainSecret123  ");
        assertThat(encrypted).isNotEqualTo("plainSecret123");
        assertThat(service.decrypt(encrypted)).isEqualTo("plainSecret123");
    }
}
