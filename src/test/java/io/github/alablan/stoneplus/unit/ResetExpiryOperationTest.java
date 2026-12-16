package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryCommands;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ResetExpiryOperation} 单元测试.
 * <p>
 * 测试策略链 (chage -d → chpasswd) 的各种场景, mock SshConnection 不建立真实 SSH 连接.
 * <p>
 * 覆盖 SPEC §12 测试要点:
 * <ul>
 *   <li>ROOT 账号对自身执行: chage -d 成功, 无 sudo 前缀</li>
 *   <li>SUDO_NOPASS 对自身执行: sudo chage -d 成功</li>
 *   <li>SUDO_PASS 对自身执行: sudo -S + stdin 喂密码, 成功</li>
 *   <li>无特权账号: 快速失败 NO_PRIVILEGED_ACCOUNT</li>
 *   <li>chage 命令不存在: Strategy 1 失败 → Strategy 2 chpasswd</li>
 *   <li>sudo 密码错误: AUTH_FAIL</li>
 *   <li>PAM 拒绝: Strategy 2 失败 → COMMAND_FAILED</li>
 * </ul>
 *
 * @author Yanglf
 */
class ResetExpiryOperationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.1.5", "deploy", 22);
    private static final String TARGET_ACCOUNT_ID = "acc-001";
    private static final String TARGET_USERNAME = "deploy";

    // ============== 辅助方法 ==============

    private ResetExpiryConfig buildConfig(TargetInfo targetInfo, boolean noOperator) {
        ResetExpiryConfig config = new ResetExpiryConfig();
        String key = IDENTITY.toString();
        config.setTargetInfoByOperatorKey(Map.of(key, targetInfo));
        config.setNoOperatorIdentityKeys(noOperator ? Set.of(key) : Set.of());
        config.setAccountIdByIdentityKey(Map.of(key, TARGET_ACCOUNT_ID));
        return config;
    }

    private TargetInfo targetInfo(AccountType operatorType) {
        return new TargetInfo(TARGET_ACCOUNT_ID, TARGET_USERNAME, "host-001", operatorType, "op-001");
    }

    private ResetExpiryOperation buildOp() {
        HostCredentialService credService = mock(HostCredentialService.class);
        when(credService.getDecryptedPassword(anyString(), anyString())).thenReturn("mockPass");
        return new ResetExpiryOperation(null, null, null, credService);
    }

    private SshConnection mockConnection() {
        return mock(SshConnection.class);
    }

    private SshConnection.CommandResult ok(String stdout) {
        return new SshConnection.CommandResult(0, stdout, "", 100);
    }

    private SshConnection.CommandResult fail(int exitCode, String stderr) {
        return new SshConnection.CommandResult(exitCode, "", stderr, 100);
    }

    // ============== 快速失败: 无特权账号 ==============

    @Nested
    @DisplayName("快速失败: 无特权账号")
    class NoPrivilegedAccount {

        @Test
        @DisplayName("noOperator=true → FAILED, category=NO_PRIVILEGED_ACCOUNT, 不执行任何命令")
        void noOperatorFastFail() {
            ResetExpiryConfig config = buildConfig(targetInfo(null), true);
            ResetExpiryOperation op = buildOp();
            SshTask task = op.createTask(IDENTITY, config);
            SshConnection conn = mockConnection();

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isFalse();
            assertThat(result.category()).contains(FailureCategory.NO_PRIVILEGED_ACCOUNT);
            assertThat(result.failureReason()).contains("无可用特权账号");
            assertThat(result.targetId()).isEqualTo(TARGET_ACCOUNT_ID);
            // 不应执行任何命令
            verify(conn, never()).exec(anyString(), anyString(), anyLong());
            verify(conn, never()).exec(anyString(), isNull(), anyLong());
        }
    }

    // ============== Strategy 1: chage -d 成功 ==============

    @Nested
    @DisplayName("Strategy 1: chage -d 成功")
    class ChageDSuccess {

        @Test
        @DisplayName("ROOT 对自身: 无 sudo 前缀, exitCode=0 → SUCCESS")
        void rootSelfSuccess() {
            ResetExpiryConfig config = buildConfig(targetInfo(AccountType.ROOT), false);
            ResetExpiryOperation op = buildOp();
            SshTask task = op.createTask(IDENTITY, config);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            assertThat((String) result.data("targetUsername")).isEqualTo(TARGET_USERNAME);
            assertThat((String) result.data("executorType")).isEqualTo("ROOT");
            assertThat(result.targetId()).isEqualTo(TARGET_ACCOUNT_ID);
        }

        @Test
        @DisplayName("SUDO_NOPASS 对自身: sudo 前缀, 无 stdin, exitCode=0 → SUCCESS")
        void sudoNopassSelfSuccess() {
            ResetExpiryConfig config = buildConfig(targetInfo(AccountType.SUDO_NOPASS), false);
            ResetExpiryOperation op = buildOp();
            SshTask task = op.createTask(IDENTITY, config);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            assertThat((String) result.data("executorType")).isEqualTo("SUDO_NOPASS");
        }

        @Test
        @DisplayName("SUDO_PASS 对自身: sudo -S + stdin 喂密码, exitCode=0 → SUCCESS")
        void sudoPassSelfSuccess() {
            ResetExpiryConfig config = buildConfig(targetInfo(AccountType.SUDO_PASS), false);
            // SUDO_PASS 需要 operatorPassword, 通过 credentialService 获取
            // 这里直接测试 Task 层 (绕过 createTask 的 credentialService 调用)
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "mySudoPass", "targetPass");
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), eq("mySudoPass\n"), anyLong())).thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            assertThat((String) result.data("executorType")).isEqualTo("SUDO_PASS");
        }
    }

    // ============== After 回查: chage -d 成功后同一连接 chage -l ==============

    @Nested
    @DisplayName("After 回查: 成功后同连接 chage -l")
    class AfterExpiryQuery {

        private static final String CHAGE_L_NEVER_OUTPUT =
                "Last password change                                    : Jan 01, 2024\n"
                + "Password expires                                        : never\n"
                + "Password inactive                                       : never\n"
                + "Account expires                                         : never\n";

        private static final String CHAGE_L_ISO_OUTPUT =
                "Last password change                                    : Jan 01, 2024\n"
                + "Password expires                                        : 2026-09-13\n"
                + "Password inactive                                       : never\n"
                + "Account expires                                         : never\n";

        @Test
        @DisplayName("chage -d 成功 + chage -l 回查 never → data.neverExpire=true, 无 expireTime")
        void afterQueryNever() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, null);
            SshConnection conn = mockConnection();
            // 调用序列: ①chage -d ②时区探测 ③chage -l
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(ok(""))                       // chage -d
                    .thenReturn(ok("Asia/Shanghai"))          // 时区探测
                    .thenReturn(ok(CHAGE_L_NEVER_OUTPUT));    // chage -l

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            assertThat(Boolean.TRUE.equals(result.data("neverExpire"))).isTrue();
            assertThat((Object) result.data("expireTime")).isNull();
        }

        @Test
        @DisplayName("chage -d 成功 + chage -l 回查 ISO 日期 → expireTime 按主机时区换算 UTC")
        void afterQueryIsoDate() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, null);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(ok(""))                       // chage -d
                    .thenReturn(ok("Asia/Shanghai"))          // 时区探测
                    .thenReturn(ok(CHAGE_L_ISO_OUTPUT));      // chage -l

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            // 2026-09-13 00:00 Asia/Shanghai = 2026-09-12T16:00:00Z
            assertThat((Instant) result.data("expireTime")).isEqualTo(Instant.parse("2026-09-12T16:00:00Z"));
            assertThat(Boolean.TRUE.equals(result.data("neverExpire"))).isFalse();
        }

        @Test
        @DisplayName("chage -d 成功 + 时区探测失败 → 按 UTC 零点解析")
        void afterQueryTimezoneProbeFailFallbackUtc() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, null);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(ok(""))                       // chage -d
                    .thenReturn(fail(1, ""))                  // 时区探测失败 → 退化 UTC
                    .thenReturn(ok(CHAGE_L_ISO_OUTPUT));      // chage -l

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            // UTC 零点
            assertThat((Instant) result.data("expireTime")).isEqualTo(Instant.parse("2026-09-13T00:00:00Z"));
        }

        @Test
        @DisplayName("chage -d 成功 + chage -l 回查失败 → 任务仍 SUCCESS, data 无 after 键")
        void afterQueryFailDoesNotFailTask() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, null);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(ok(""))                       // chage -d
                    .thenReturn(ok("UTC"))                    // 时区探测
                    .thenReturn(fail(1, "chage: user 'x' does not exist"));  // chage -l 失败

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHAGE_D");
            assertThat((Object) result.data("expireTime")).isNull();
            assertThat((Object) result.data("neverExpire")).isNull();
        }

        @Test
        @DisplayName("SUDO_PASS: chage -l 回查沿用 sudo -S 前缀 + 同一 stdin 密码")
        void sudoPassAfterQueryUsesSameSudoContext() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "mySudoPass", "targetPass");
            SshConnection conn = mockConnection();
            // chage -d 与 chage -l 都带 sudo stdin; 时区探测不带
            when(conn.exec(anyString(), eq("mySudoPass\n"), anyLong()))
                    .thenReturn(ok(""))                       // chage -d
                    .thenReturn(ok(CHAGE_L_NEVER_OUTPUT));    // chage -l
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(ok("Asia/Shanghai"));         // 时区探测

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat(Boolean.TRUE.equals(result.data("neverExpire"))).isTrue();
            // chage -d + chage -l 两次都带 sudo stdin
            verify(conn, times(2)).exec(anyString(), eq("mySudoPass\n"), anyLong());
        }
    }

    // ============== Strategy 1 失败 → Strategy 2 ==============

    @Nested
    @DisplayName("Strategy 降级: chage 失败 → chpasswd")
    class StrategyFallback {

        @Test
        @DisplayName("chage 命令不存在 (exit=127) → chpasswd 成功 → SUCCESS(CHPASSWD)")
        void chageNotFoundFallbackToChpasswd() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, "targetPass");
            SshConnection conn = mockConnection();
            // 第一次调用 (chage) 失败, 第二次调用 (chpasswd) 成功
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(fail(127, "bash: chage: command not found"))
                    .thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHPASSWD");
        }

        @Test
        @DisplayName("chage 失败 + 无目标密码 → FAILED(COMMAND_FAILED)")
        void chageFailNoTargetPassword() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, null);
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(fail(1, "chage: user 'x' does not exist"));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isFalse();
            assertThat(result.category()).contains(FailureCategory.COMMAND_FAILED);
            assertThat(result.failureReason()).contains("无目标账号密码");
        }

        @Test
        @DisplayName("chage 失败 + chpasswd PAM 拒绝 → FAILED(COMMAND_FAILED)")
        void chpasswdPamReject() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.ROOT), false, null, "targetPass");
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(fail(1, "chage: failed"))
                    .thenReturn(fail(1, "chpasswd: PAM: Authentication failure"));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isFalse();
            assertThat(result.category()).contains(FailureCategory.COMMAND_FAILED);
        }

        @Test
        @DisplayName("SUDO_PASS: chage 失败 → chpasswd 多行 stdin (sudoPass + user:pass) → SUCCESS")
        void sudoPassFallbackToChpasswdMultiLineInput() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "mySudoPass", "targetPass");
            SshConnection conn = mockConnection();
            // chage 失败 (command not found, 非 sudo 认证失败)
            when(conn.exec(anyString(), eq("mySudoPass\n"), anyLong()))
                    .thenReturn(fail(127, "bash: chage: command not found"));
            // chpasswd 成功: 命令是 "LC_ALL=C sudo -S LC_ALL=C chpasswd", stdin 是多行 "sudoPass\nuser:pass\n"
            when(conn.exec(eq("LC_ALL=C sudo -S LC_ALL=C chpasswd"), eq("mySudoPass\ndeploy:targetPass\n"), anyLong()))
                    .thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHPASSWD");
            verify(conn).exec(eq("LC_ALL=C sudo -S LC_ALL=C chpasswd"), eq("mySudoPass\ndeploy:targetPass\n"), anyLong());
        }

        @Test
        @DisplayName("SUDO_PASS 登记但远端实际免密: 两行喂法 missing new password → 翻转 sudo -n 单行 → SUCCESS")
        void sudoPassMislabelFlipsToNopassFeed() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "mySudoPass", "targetPass");
            SshConnection conn = mockConnection();
            // Strategy 1: chage -d 失败 (非 sudo 认证失败) → 降级 chpasswd
            when(conn.exec(anyString(), eq("mySudoPass\n"), anyLong()))
                    .thenReturn(fail(127, "bash: chage: command not found"));
            // chpasswd 第一次: 两行喂法, sudo 实际免密不消费密码行 → chpasswd 把 sudo 密码行当输入
            when(conn.exec(eq("LC_ALL=C sudo -S LC_ALL=C chpasswd"), eq("mySudoPass\ndeploy:targetPass\n"), anyLong()))
                    .thenReturn(fail(1, "chpasswd: line 1: missing new password\nchpasswd: error detected, changes ignored"));
            // 翻转①: sudo -n + 单行 stdin → 成功
            when(conn.exec(eq(ResetExpiryCommands.CHPASSWD_SUDO_NOPASS_STRICT), eq("deploy:targetPass\n"), anyLong()))
                    .thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHPASSWD");
            verify(conn).exec(eq(ResetExpiryCommands.CHPASSWD_SUDO_NOPASS_STRICT),
                    eq("deploy:targetPass\n"), anyLong());
        }

        @Test
        @DisplayName("SUDO_NOPASS 登记但远端实际要密码: 免密喂法 no tty → 翻转 sudo -S 两行 → SUCCESS")
        void sudoNopassMislabelFlipsToSudoPassFeed() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_NOPASS), false, "mySudoPass", "targetPass");
            SshConnection conn = mockConnection();
            // chage -d (免密形式, stdin null) 与 chpasswd 第一次 (echo 免密形式, stdin null) 都因无 tty 无法提示而失败
            when(conn.exec(anyString(), isNull(), anyLong()))
                    .thenReturn(fail(1, "sudo: no tty present and no askpass program specified"))
                    .thenReturn(fail(1, "sudo: no tty present and no askpass program specified"));
            // 翻转②: sudo -S + 两行 stdin → 成功
            when(conn.exec(eq("LC_ALL=C sudo -S LC_ALL=C chpasswd"), eq("mySudoPass\ndeploy:targetPass\n"), anyLong()))
                    .thenReturn(ok(""));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isTrue();
            assertThat((String) result.data("strategy")).isEqualTo("CHPASSWD");
            verify(conn).exec(eq("LC_ALL=C sudo -S LC_ALL=C chpasswd"), eq("mySudoPass\ndeploy:targetPass\n"), anyLong());
        }
    }

    // ============== sudo 认证失败 ==============

    @Nested
    @DisplayName("sudo 认证失败")
    class SudoAuthFailure {

        @Test
        @DisplayName("sudo 密码错误 (stderr 含 'sorry, try again') → FAILED(AUTH_FAIL), 不降级")
        void sudoPasswordWrong() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "wrongPass", "targetPass");
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), eq("wrongPass\n"), anyLong()))
                    .thenReturn(fail(1, "[sudo] password for deploy: Sorry, try again."));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isFalse();
            assertThat(result.category()).contains(FailureCategory.AUTH_FAIL);
            assertThat(result.failureReason()).contains("sudo 认证失败");
            // 不应尝试 chpasswd (sudo 密码错了 chpasswd 也会失败)
            verify(conn, never()).exec(anyString(), isNull(), eq(ResetExpiryCommands.CHPASSWD_TIMEOUT_MS));
        }

        @Test
        @DisplayName("sudo incorrect password → FAILED(AUTH_FAIL)")
        void sudoIncorrectPassword() {
            ResetExpiryOperation.ResetExpiryTask task = new ResetExpiryOperation.ResetExpiryTask(
                    IDENTITY, targetInfo(AccountType.SUDO_PASS), false, "wrongPass", "targetPass");
            SshConnection conn = mockConnection();
            when(conn.exec(anyString(), eq("wrongPass\n"), anyLong()))
                    .thenReturn(fail(1, "sudo: incorrect password"));

            TaskResult result = task.execute(conn);

            assertThat(result.success()).isFalse();
            assertThat(result.category()).contains(FailureCategory.AUTH_FAIL);
        }
    }

    // ============== 命令构建验证 ==============

    @Nested
    @DisplayName("命令构建")
    class CommandBuilding {

        @Test
        @DisplayName("ROOT: chage -d 无 sudo 前缀")
        void rootCommand() {
            String cmd = ResetExpiryCommands.buildChageCommand("deploy", true, false);
            assertThat(cmd).startsWith("chage -d");
            assertThat(cmd).doesNotContain("sudo");
            assertThat(cmd).contains("deploy");
        }

        @Test
        @DisplayName("SUDO_NOPASS: LC_ALL=C sudo chage -d (无 -S)")
        void sudoNopassCommand() {
            String cmd = ResetExpiryCommands.buildChageCommand("deploy", false, false);
            assertThat(cmd).startsWith("LC_ALL=C sudo chage -d");
            assertThat(cmd).doesNotContain("-S");
        }

        @Test
        @DisplayName("SUDO_PASS: LC_ALL=C sudo -S chage -d")
        void sudoPassCommand() {
            String cmd = ResetExpiryCommands.buildChageCommand("deploy", false, true);
            assertThat(cmd).startsWith("LC_ALL=C sudo -S chage -d");
        }

        @Test
        @DisplayName("chage -l 回查命令 locale 锁: sudo 前后各一份 (ROOT / SUDO_NOPASS / SUDO_PASS)")
        void chageListCommand_locksLocale() {
            // 这条命令两个位置都要锁: 前置锁 sudo 自身消息 (失败分类靠英文关键词), 后置锁 chage 输出
            // (stdout 交 ChageOutputParser 解析, 不再随主机 LANG 变中文标签/never/日期/全角冒号)
            assertThat(ResetExpiryCommands.buildChageListCommand("deploy", true, false))
                    .isEqualTo("LC_ALL=C chage -l deploy");
            assertThat(ResetExpiryCommands.buildChageListCommand("deploy", false, false))
                    .isEqualTo("LC_ALL=C sudo LC_ALL=C chage -l deploy");
            assertThat(ResetExpiryCommands.buildChageListCommand("deploy", false, true))
                    .isEqualTo("LC_ALL=C sudo -S LC_ALL=C chage -l deploy");
        }

        @Test
        @DisplayName("isSudoAuthFailure 关键词匹配 (判定已收口到 RemoteFailureKeywords)")
        void sudoAuthFailureDetection() {
            assertThat(RemoteFailureKeywords.isSudoAuthFailure("Sorry, try again.")).isTrue();
            assertThat(RemoteFailureKeywords.isSudoAuthFailure("sudo: incorrect password")).isTrue();
            assertThat(RemoteFailureKeywords.isSudoAuthFailure("[sudo] password for user:")).isFalse();
            assertThat(RemoteFailureKeywords.isSudoAuthFailure("")).isFalse();
            assertThat(RemoteFailureKeywords.isSudoAuthFailure(null)).isFalse();
        }

        @Test
        @DisplayName("SUDO_PASS chpasswd: 命令不含 echo pipe, 仅带 locale 锁的 'sudo -S chpasswd'")
        void sudoPassChpasswdCommand() {
            String cmd = ResetExpiryCommands.buildChpasswdCommand("deploy", "pass123", false, true);
            assertThat(cmd).isEqualTo("LC_ALL=C sudo -S LC_ALL=C chpasswd");
            assertThat(cmd).doesNotContain("echo");
            assertThat(cmd).doesNotContain("deploy");
        }

        @Test
        @DisplayName("ROOT chpasswd: echo pipe 包含 user:pass")
        void rootChpasswdCommand() {
            String cmd = ResetExpiryCommands.buildChpasswdCommand("deploy", "pass123", true, false);
            assertThat(cmd).isEqualTo("echo 'deploy:pass123' | chpasswd");
        }

        @Test
        @DisplayName("buildSudoPassChpasswdInput: 多行 stdin (sudo密码 + user:pass)")
        void sudoPassChpasswdInput() {
            String input = ResetExpiryCommands.buildSudoPassChpasswdInput("sudoPass", "deploy", "targetPass");
            assertThat(input).isEqualTo("sudoPass\ndeploy:targetPass\n");
        }
    }

    // ============== targetId 透传 ==============

    @Nested
    @DisplayName("targetId 透传")
    class TargetIdPassthrough {

        @Test
        @DisplayName("成功时 targetId = targetAccountId")
        void successTargetId() {
            ResetExpiryConfig config = buildConfig(targetInfo(AccountType.ROOT), false);
            ResetExpiryOperation op = buildOp();
            SshTask task = op.createTask(IDENTITY, config);

            assertThat(task.targetId()).isEqualTo(TARGET_ACCOUNT_ID);
        }

        @Test
        @DisplayName("targetInfo 为 null 时 targetId = null")
        void nullTargetInfo() {
            ResetExpiryConfig config = new ResetExpiryConfig();
            config.setTargetInfoByOperatorKey(Map.of());
            config.setNoOperatorIdentityKeys(Set.of());
            ResetExpiryOperation op = buildOp();
            SshTask task = op.createTask(IDENTITY, config);

            assertThat(task.targetId()).isNull();
        }
    }
}
