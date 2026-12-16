package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PathGuard#guardElevated} 单测 (V13.5).
 * <p>
 * 这一层在提权通道上是<b>唯一防线</b>: root 身份下写 {@code /proc/sysrq-trigger} 能直接
 * 搞死机器, 而 SFTP 侧那套 canonicalPath 在高权限模式下根本跑不起来. 所以黑名单 /
 * 越界 / 三要素文案都必须原样成立.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class PathGuardElevatedTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Mock
    private SudoSession sudo;
    @Mock
    private RemoteFileTransport transport;

    private final PathGuard pathGuard = new PathGuard();

    private static FileScope hostScope() {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22), AccountType.SUDO_PASS);
    }

    private static FileScope deployScope() {
        return new FileScope("h1", "a1", "/opt/myapp", false, ScopeKind.PROCESS_DEPLOY, false,
                new HostIdentity("10.0.0.1", "ops", 22), AccountType.SUDO_PASS);
    }

    private static RemoteFileTransport.RawExecResult ok(String stdout) {
        return new RemoteFileTransport.RawExecResult(0, stdout.getBytes(StandardCharsets.UTF_8), "", false);
    }

    private static RemoteFileTransport.RawExecResult fail(int exit, String stderr) {
        return new RemoteFileTransport.RawExecResult(exit, new byte[0], stderr, false);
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

    @BeforeEach
    void setUp() throws IOException {
        lenient().when(sudo.username()).thenReturn("ops");
        lenient().when(sudo.run(anyString())).thenReturn(ok("/etc/ssh/sshd_config\n"));
    }

    @Test
    void returnsCanonicalFromRemoteReadlink() {
        assertThat(pathGuard.guardElevated(sudo, hostScope(), "/etc/../etc/ssh/sshd_config"))
                .isEqualTo("/etc/ssh/sshd_config");
    }

    @Test
    void blankOrRelativePath_rejectedWithoutAnyRemoteCall() {
        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), "  ")))
                .isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), "etc/passwd")))
                .isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), null)))
                .isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        verifyNoInteractions(sudo);
    }

    @Test
    void emptyReadlinkOutput_isNotFound() throws IOException {
        // 只在提权环节没出问题时才把"空输出"解释为路径不存在
        when(sudo.run(anyString())).thenReturn(ok(""));

        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), "/nope")))
                .isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
    }

    @Test
    void cannotBeTrickedByNonZeroExitToSkipNotFound() throws IOException {
        // readlink -f 对不存在的路径返回非 0: 用 mock 的 assertSudoOk 不抛, 走空输出分支
        when(sudo.run(anyString())).thenReturn(fail(1, ""));

        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), "/nope")))
                .isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
    }

    @Test
    void forbiddenVirtualRoot_isRejected_evenUnderRoot() throws IOException {
        // root 身份下这是唯一防线: 写 /proc/sysrq-trigger 能直接搞死机器
        for (String forbidden : new String[]{"/proc", "/proc/sysrq-trigger", "/sys/kernel",
                "/dev/sda", "/run/systemd"}) {
            when(sudo.run(anyString())).thenReturn(ok(forbidden + "\n"));

            assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), forbidden)))
                    .as("系统虚拟目录 %s 必须被拦下", forbidden)
                    .isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        }
    }

    @Test
    void forbiddenRoot_isJudgedOnCanonicalNotOnUserInput() throws IOException {
        // 用软链/别名绕: 用户传 /opt/link, 远端解析后落在 /etc/proc? — 判定必须发生在 canonical 上
        when(sudo.run(anyString())).thenReturn(ok("/proc/self/environ\n"));

        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, hostScope(), "/opt/innocent-link")))
                .isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
    }

    @Test
    void deployScope_isStillLockedEvenWithSudo() throws IOException {
        when(sudo.run(anyString())).thenReturn(ok("/etc/passwd\n"));

        assertThat(codeOf(() -> pathGuard.guardElevated(sudo, deployScope(), "/etc/passwd")))
                .isEqualTo(ResultCode.FILE_PATH_OUT_OF_SCOPE.getCode());
    }

    @Test
    void deployScope_allowsInsidePath() throws IOException {
        when(sudo.run(anyString())).thenReturn(ok("/opt/myapp/conf/app.yml\n"));

        assertThat(pathGuard.guardElevated(sudo, deployScope(), "/opt/myapp/../myapp/conf/app.yml"))
                .isEqualTo("/opt/myapp/conf/app.yml");
    }

    @Test
    void sudoFailure_isNotMaskedAsNotFound() throws IOException {
        // 用真 SudoSession + mock transport: 必须报提权问题, 不能伪装成"文件不存在"
        SudoSession real = SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT);
        when(transport.username()).thenReturn("ops");
        when(transport.execBytes(anyString(), any(), any())).thenReturn(
                new RemoteFileTransport.RawExecResult(1, new byte[0],
                        "ops is not in the sudoers file\n", false));

        assertThat(codeOf(() -> pathGuard.guardElevated(real, hostScope(), "/root/x")))
                .isEqualTo(ResultCode.FILE_NO_SUDO_PRIVILEGE.getCode());
    }
}
