package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link SudoSessionFactory} 单测 — 这是"能不能以 root 身份动别人文件"的唯一闸门.
 * <p>
 * 两条必须钉死的性质:
 * <ol>
 *   <li>NORMAL / 账号类型缺失 → 一律 30_125, 且<b>根本不去取密码</b></li>
 *   <li>不需要密码的类型 (ROOT / SUDO_NOPASS) → <b>不碰 CredentialProvider</b>
 *       (明文密码不该为了一次提权被无谓地解密到堆里)</li>
 * </ol>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class SudoSessionFactoryTest {

    @Mock
    private CredentialProvider credentialProvider;
    @Mock
    private RemoteFileTransport transport;

    private SudoSessionFactory factory;

    @BeforeEach
    void setUp() {
        factory = new SudoSessionFactory(credentialProvider, new StonePlusProperties());
    }

    private static FileScope scope(AccountType type) {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22), type);
    }

    /** 账号类型缺失的 FileScope (兼容构造) —— 生产路径不会出现, 但保守判定必须是拒绝 */
    private static FileScope scopeWithoutType() {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22));
    }

    private static int codeOf(ThrowingCallable callable) {
        try {
            callable.call();
        } catch (BusinessException e) {
            return e.getCode();
        } catch (Throwable t) {
            throw new AssertionError("期望 BusinessException, 实际: " + t, t);
        }
        throw new AssertionError("期望抛出 BusinessException, 但没有异常");
    }

    @Test
    void normalAccount_isRejectedWithoutTouchingCredentials() {
        assertThat(codeOf(() -> factory.open(scope(AccountType.NORMAL), transport)))
                .isEqualTo(ResultCode.FILE_NO_SUDO_PRIVILEGE.getCode());
        verifyNoInteractions(credentialProvider);
    }

    @Test
    void accountTypeMissing_isRejected() {
        assertThat(codeOf(() -> factory.open(scopeWithoutType(), transport)))
                .isEqualTo(ResultCode.FILE_NO_SUDO_PRIVILEGE.getCode());
        verifyNoInteractions(credentialProvider);
    }

    @Test
    void rejectedAccount_doesNotRunAnyRemoteCommand() throws Exception {
        try {
            factory.open(scope(AccountType.NORMAL), transport);
        } catch (BusinessException ignored) {
            // 期望
        }
        verifyNoInteractions(transport);
    }

    @Test
    void root_needsNoPassword() {
        SudoSession session = factory.open(scope(AccountType.ROOT), transport);

        assertThat(session.accountType()).isEqualTo(AccountType.ROOT);
        assertThat(session.usesSudo()).isFalse();
        verifyNoInteractions(credentialProvider);
    }

    @Test
    void sudoNoPass_needsNoPassword() {
        SudoSession session = factory.open(scope(AccountType.SUDO_NOPASS), transport);

        assertThat(session.accountType()).isEqualTo(AccountType.SUDO_NOPASS);
        assertThat(session.usesSudo()).isTrue();
        verifyNoInteractions(credentialProvider);
    }

    @Test
    void sudoPass_withoutStoredPassword_isRejected() {
        when(credentialProvider.provide(any())).thenReturn(null);

        assertThat(codeOf(() -> factory.open(scope(AccountType.SUDO_PASS), transport)))
                .isEqualTo(ResultCode.FILE_SUDO_AUTH_FAILED.getCode());
    }

    @Test
    void sudoPass_blankPassword_isRejected() {
        when(credentialProvider.provide(any())).thenReturn("   ");

        assertThat(codeOf(() -> factory.open(scope(AccountType.SUDO_PASS), transport)))
                .isEqualTo(ResultCode.FILE_SUDO_AUTH_FAILED.getCode());
    }

    @Test
    void sudoPass_withPassword_buildsSession() {
        when(credentialProvider.provide(any())).thenReturn("s3cr3t");

        SudoSession session = factory.open(scope(AccountType.SUDO_PASS), transport);

        assertThat(session.accountType()).isEqualTo(AccountType.SUDO_PASS);
        assertThat(session.usesSudo()).isTrue();
    }

    @Test
    void passwordNeverLeaksIntoExceptionMessage() {
        when(credentialProvider.provide(any())).thenReturn(null);

        assertThatThrownBy(() -> factory.open(scope(AccountType.SUDO_PASS), transport))
                .hasMessageNotContaining("s3cr3t");
    }
}
