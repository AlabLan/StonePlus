package io.github.alablan.stoneplus.file.dto;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link FileScope#sudoCapable()} 单测 — 高权限能力的唯一判据.
 * <p>
 * 保守原则: 判定不出来 (null) 就是"不能提权". 宁可少给一个权限, 不可多给.
 *
 * @author Yanglf
 */
class FileScopeTest {

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "ops", 22);

    private static FileScope scopeOf(AccountType type) {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false, IDENTITY, type);
    }

    @Test
    void rootAndSudoAccountsAreCapable() {
        assertThat(scopeOf(AccountType.ROOT).sudoCapable()).isTrue();
        assertThat(scopeOf(AccountType.SUDO_NOPASS).sudoCapable()).isTrue();
        assertThat(scopeOf(AccountType.SUDO_PASS).sudoCapable()).isTrue();
    }

    @Test
    void normalAccountIsNotCapable() {
        assertThat(scopeOf(AccountType.NORMAL).sudoCapable()).isFalse();
    }

    @Test
    void missingAccountTypeIsNotCapable() {
        // 兼容构造 (测试 / 历史调用点) 不带账号类型 —— 必须是拒绝, 不能是放行
        FileScope legacy = new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false, IDENTITY);

        assertThat(legacy.accountType()).isNull();
        assertThat(legacy.sudoCapable()).isFalse();
    }

    @Test
    void scopeCarriesIdentityAndRootUnchanged() {
        FileScope s = scopeOf(AccountType.SUDO_PASS);

        assertThat(s.identity()).isEqualTo(IDENTITY);
        assertThat(s.root()).isEqualTo("/home/ops");
        assertThat(s.allowEscape()).isTrue();
        assertThat(s.kind()).isEqualTo(ScopeKind.HOST);
    }
}
