package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * {@link SudoSession} 单测 — 提权前缀 / stdin 喂密 / 失败分类.
 * <p>
 * 失败分类是重点: "密码不对"、"不在 sudoers"、"requiretty" 是三种完全不同的处境,
 * 合成一句"操作失败"等于让用户无从下手; 而"命令自己非零退出"绝不能被误报成提权有问题.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class SudoSessionTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Mock
    private RemoteFileTransport transport;

    private final List<String> commands = new ArrayList<>();
    private final List<String> stdins = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        lenient().when(transport.username()).thenReturn("ops");
        lenient().when(transport.execBytes(anyString(), any(), any())).thenAnswer(inv -> {
            commands.add(inv.getArgument(0));
            stdins.add(inv.getArgument(1));
            return new RemoteFileTransport.RawExecResult(0, new byte[0], "", false);
        });
    }

    private static RemoteFileTransport.RawExecResult result(int exit, String stdout, String stderr) {
        return new RemoteFileTransport.RawExecResult(exit, stdout.getBytes(StandardCharsets.UTF_8), stderr, false);
    }

    private static RemoteFileTransport.RawExecResult timedOut() {
        return new RemoteFileTransport.RawExecResult(null, new byte[0], "", true);
    }

    /** 断言业务码 — 不用 assertj 的 extracting(泛型推导在 Throwable 上易踩坑), 显式取值 */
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

    // ============== 前缀与 stdin ==============

    @Test
    void root_runsBareCommandWithoutSudo() throws IOException {
        SudoSession.of(transport, AccountType.ROOT, null, TIMEOUT).run("cat -- /etc/passwd");

        assertThat(commands).containsExactly("cat -- /etc/passwd");
        assertThat(stdins).containsExactly((String) null);
    }

    @Test
    void sudoNoPass_usesDashN() throws IOException {
        SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT).run("cat -- /root/.ssh/config");

        assertThat(commands).containsExactly("LC_ALL=C sudo -n -p '' cat -- /root/.ssh/config");
        assertThat(stdins).containsExactly((String) null);
    }

    @Test
    void sudoPass_feedsPasswordOnStdin() throws IOException {
        SudoSession.of(transport, AccountType.SUDO_PASS, "s3cr3t", TIMEOUT).run("cat -- /root/x");

        assertThat(commands).containsExactly("LC_ALL=C sudo -S -p '' cat -- /root/x");
        // 密码只在 stdin 里, 不进命令行 (进程列表 / 审计 / 日志都看不到)
        assertThat(stdins).containsExactly("s3cr3t\n");
        assertThat(commands.get(0)).doesNotContain("s3cr3t");
    }

    @Test
    void runAsLogin_neverPrefixesOrFeedsStdin() throws IOException {
        SudoSession.of(transport, AccountType.SUDO_PASS, "s3cr3t", TIMEOUT)
                .runAsLogin(SudoCommands.mktempDir());

        assertThat(commands).containsExactly("mktemp -d /tmp/stone-plus-sudo-XXXXXX");
        assertThat(stdins).containsExactly((String) null);
    }

    @Test
    void usesSudo_isFalseOnlyForRoot() {
        assertThat(SudoSession.of(transport, AccountType.ROOT, null, TIMEOUT).usesSudo()).isFalse();
        assertThat(SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT).usesSudo()).isTrue();
        assertThat(SudoSession.of(transport, AccountType.SUDO_PASS, "x", TIMEOUT).usesSudo()).isTrue();
    }

    // ============== 失败分类 ==============

    private SudoSession session() {
        return SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT);
    }

    @Test
    void wrongPassword_mapsToSudoAuthFailed() {
        RemoteFileTransport.RawExecResult r = result(1, "", "sudo: Sorry, try again.\n");

        assertThat(codeOf(() -> session().assertOk(r, "读取", "/etc/ssh/sshd_config")))
                .isEqualTo(ResultCode.FILE_SUDO_AUTH_FAILED.getCode());
        assertThatThrownBy(() -> session().assertOk(r, "读取", "/etc/ssh/sshd_config"))
                .hasMessageContaining("sudo 密码与登录密码不一致");
    }

    @Test
    void incorrectPasswordKeyword_alsoMapsToSudoAuthFailed() {
        RemoteFileTransport.RawExecResult r = result(1, "", "sudo: 1 incorrect password attempt");

        assertThat(codeOf(() -> session().assertOk(r, "读取", "/x")))
                .isEqualTo(ResultCode.FILE_SUDO_AUTH_FAILED.getCode());
    }

    @Test
    void notInSudoers_mapsToNoSudoPrivilege() {
        RemoteFileTransport.RawExecResult r = result(1, "",
                "ops is not in the sudoers file.  This incident will be reported.\n");

        assertThat(codeOf(() -> session().assertOk(r, "读取", "/root/x")))
                .isEqualTo(ResultCode.FILE_NO_SUDO_PRIVILEGE.getCode());
        assertThatThrownBy(() -> session().assertOk(r, "读取", "/root/x"))
                .hasMessageContaining("sudoers 未授予");
    }

    @Test
    void requireTty_mapsToDedicatedCode() {
        RemoteFileTransport.RawExecResult r = result(1, "",
                "sudo: sorry, you must have a tty to run sudo\n");

        assertThat(codeOf(() -> session().assertOk(r, "读取", "/root/x")))
                .isEqualTo(ResultCode.FILE_SUDO_REQUIRE_TTY.getCode());
        assertThatThrownBy(() -> session().assertOk(r, "读取", "/root/x"))
                .hasMessageContaining("requiretty");
    }

    @Test
    void exit127_mapsToUnsupported() {
        RemoteFileTransport.RawExecResult r = result(127, "", "sh: sudo: not found\n");

        assertThat(codeOf(() -> session().assertOk(r, "读取", "/root/x")))
                .isEqualTo(ResultCode.FILE_OP_UNSUPPORTED.getCode());
    }

    @Test
    void timeout_isReportedAsTimeoutNotAsAuthProblem() {
        assertThat(codeOf(() -> session().assertOk(timedOut(), "读取", "/root/x")))
                .isEqualTo(ResultCode.FILE_OPERATION_FAILED.getCode());
        assertThatThrownBy(() -> session().assertOk(timedOut(), "读取", "/root/x"))
                .hasMessageContaining("超时");
    }

    @Test
    void otherFailure_includesRemoteReason() {
        RemoteFileTransport.RawExecResult r = result(1, "", "head: cannot open '/x' for reading\n");

        assertThatThrownBy(() -> session().assertOk(r, "读取", "/x"))
                .hasMessageContaining("head: cannot open");
    }

    @Test
    void assertSudoOk_plainFailureDoesNotThrow_butAssertOkDoes() {
        // readlink -f 对不存在的路径返回非 0 —— 那是业务失败 (→ 文件不存在), 不是提权坏了;
        // 反过来也不能让提权失败伪装成"文件不存在"
        RemoteFileTransport.RawExecResult r = result(1, "", "");

        assertThatCode(() -> session().assertSudoOk(r, "解析路径", "/nope")).doesNotThrowAnyException();
        assertThatThrownBy(() -> session().assertOk(r, "解析路径", "/nope"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void assertSudoOk_stillThrowsForSudoLevelFailures() {
        RemoteFileTransport.RawExecResult r = result(1, "", "sudo: a password is required\n");

        assertThatThrownBy(() -> session().assertSudoOk(r, "解析路径", "/x"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void okResult_passesBothChecks() {
        assertThatCode(() -> {
            session().assertOk(result(0, "out", ""), "读取", "/x");
            session().assertSudoOk(result(0, "out", ""), "读取", "/x");
        }).doesNotThrowAnyException();
    }

    @Test
    void failureReason_prefersStderrFirstNonBlankLine() {
        assertThat(SudoSession.failureReason(result(1, "stdout line", "\n\n  err line\nsecond")))
                .isEqualTo("err line");
        assertThat(SudoSession.failureReason(result(1, "stdout line", "")))
                .isEqualTo("stdout line");
        assertThat(SudoSession.failureReason(result(3, "", "")))
                .isEqualTo("命令退出码 3");
    }
}
