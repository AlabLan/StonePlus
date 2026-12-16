package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordOperation.ChangePasswordTask;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryCommands;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * changePassword 证据链单元测试 (SPEC_CHANGE_PASSWORD §1.2 / §8) — mock SshConnection, 不连真机.
 * <p>
 * 锁定的核心判定表:
 * <pre>
 * exit 0 ∧ 指纹变化    → SUCCESS  (hashChanged=true)
 * exit 0 ∧ 指纹不可得  → SUCCESS  (弱证据, hashFingerprint=unavailable)
 * exit 0 ∧ 指纹未变化  → STATE_UNKNOWN (矛盾态, 不写 last_check_*)
 * exit ≠ 0             → FAILED   (sudo 认证 / 主机策略 / 通用分类)
 * </pre>
 * 另覆盖三条快速失败 (无特权账号 / 新密码不可得 / SUDO_PASS 密码不可得) ——
 * 它们必须<b>不产生任何 exec</b>.
 */
@ExtendWith(MockitoExtension.class)
class ChangePasswordTaskTest {

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "opsuser", 22);
    private static final String ACCOUNT_ID = "acc-1";
    private static final String NEW_PWD = "Abcdef1234!x";

    private static final String CHAGE_NEVER = """
            Last password change                                    : Sep 17, 2026
            Password expires                                        : never
            """;

    // ============== 成功路径 ==============

    @Test
    void fingerprintChanged_successWithStrongEvidence() {
        SshConnection conn = conn(List.of("0123456789abcdef", "fedcba9876543210"),
                okWrite(), CHAGE_NEVER);

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.targetId()).isEqualTo(ACCOUNT_ID);
        assertThat(bool(r, ChangePasswordTask.DATA_HASH_CHANGED)).isTrue();
        assertThat(str(r, ChangePasswordTask.DATA_HASH_FINGERPRINT)).isEqualTo("available");
        assertThat(str(r, ChangePasswordTask.DATA_STRATEGY)).isEqualTo("CHPASSWD");
        // chage 回查成功 -> never 路径 (expireTime 不带进 data)
        assertThat(bool(r, ChangePasswordTask.DATA_EXPIRE_VERIFIED)).isTrue();
        assertThat(bool(r, ChangePasswordTask.DATA_NEVER_EXPIRE)).isTrue();
        assertThat((Object) r.data(ChangePasswordTask.DATA_EXPIRE_TIME)).isNull();
    }

    @Test
    void fingerprintUnavailable_weakEvidenceStillSuccess() {
        // getent/sha256sum 缺失: 只有 exit 0 这一个证据. 不伪造指纹、不硬判失败,
        // 标成弱证据交给日志表 (verified=0) 与运维判断
        SshConnection conn = conn(java.util.Arrays.asList(null, null), okWrite(), CHAGE_NEVER);

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(str(r, ChangePasswordTask.DATA_HASH_FINGERPRINT)).isEqualTo("unavailable");
        assertThat(bool(r, ChangePasswordTask.DATA_HASH_CHANGED)).isFalse();
    }

    @Test
    void fingerprintUnchanged_stateUnknown() {
        SshConnection conn = conn(List.of("0123456789abcdef", "0123456789abcdef"),
                okWrite(), CHAGE_NEVER);

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.STATE_UNKNOWN);
        assertThat(bool(r, ChangePasswordTask.DATA_HASH_CHANGED)).isFalse();
        assertThat(r.failureReason()).contains("指纹未变化");
    }

    @Test
    void chageUnavailable_expireNotVerified() {
        SshConnection conn = conn(List.of("0123456789abcdef", "fedcba9876543210"),
                okWrite(), "boom");

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(bool(r, ChangePasswordTask.DATA_EXPIRE_VERIFIED)).isFalse();
        assertThat((Object) r.data(ChangePasswordTask.DATA_EXPIRE_TIME)).isNull();
    }

    // ============== 失败路径 ==============

    @Test
    void sudoAuthFailure_classifiedAsAuthFail() {
        SshConnection conn = conn(List.of("0123456789abcdef"),
                new SshConnection.CommandResult(1, "", "sudo: 1 incorrect password attempt", 1), null);

        TaskResult r = task(AccountType.SUDO_PASS, "sudoPwd").doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.AUTH_FAIL);
        assertThat(r.failureReason()).contains("sudo 认证失败");
    }

    @Test
    void pamRejection_messagePointsToHostPolicy() {
        SshConnection conn = conn(List.of("0123456789abcdef"),
                new SshConnection.CommandResult(1, "", "BAD PASSWORD: it is too short", 1), null);

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.COMMAND_FAILED);
        // 文案必须点明"主机侧策略更严", 否则用户拿着平台侧已通过的密码反复重试
        assertThat(r.failureReason()).contains("主机密码复杂度策略");
    }

    @Test
    void otherNonZeroExit_remainsCommandFailed() {
        SshConnection conn = conn(List.of("0123456789abcdef"),
                new SshConnection.CommandResult(1, "", "user 'ghost' does not exist", 1), null);

        TaskResult r = task(AccountType.ROOT, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.COMMAND_FAILED);
        assertThat(r.failureReason()).contains("chpasswd 失败");
    }

    // ============== sudo 喂法翻转重试 (登记类型与远端实际不符) ==============

    @Test
    void sudoPassDeclaredButActuallyNopass_flipsToStrictSingleLine() {
        // 真实场景 (deployer 类机器): sudoers NOPASSWD 但平台登记 SUDO_PASS —
        // 第一次两行喂法 sudo 不消费密码行, chpasswd 把 sudo 密码行当输入 → missing new password;
        // 翻转: sudo -n + 单行 user:pass → 成功. 探针维持 declared 的 -S 形式 (NOPASSWD 下依然可用)
        List<String> cmds = new ArrayList<>();
        List<String> stdins = new ArrayList<>();
        SshConnection conn = flipConn(cmds, stdins, List.of(
                new SshConnection.CommandResult(1, "",
                        "chpasswd: line 1: missing new password\nchpasswd: error detected, changes ignored", 5),
                okWrite()));

        TaskResult r = task(AccountType.SUDO_PASS, "sudoPwd").doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(bool(r, ChangePasswordTask.DATA_HASH_CHANGED)).isTrue();
        List<String> writeCmds = cmds.stream().filter(c -> c.contains("chpasswd")).toList();
        assertThat(writeCmds).containsExactly(
                "LC_ALL=C sudo -S LC_ALL=C chpasswd",
                ResetExpiryCommands.CHPASSWD_SUDO_NOPASS_STRICT);
        // 第一次 = 两行 (sudo 密码 + user:pass); 翻转后 = 单行 user:pass
        assertThat(stdins.get(cmds.indexOf(writeCmds.get(0)))).isEqualTo("sudoPwd\nroot:Abcdef1234!x\n");
        assertThat(stdins.get(cmds.indexOf(writeCmds.get(1)))).isEqualTo("root:Abcdef1234!x\n");
    }

    @Test
    void sudoNopassDeclaredButActuallyNeedsPassword_flipsToSudoPassFeed() {
        // 反向登记错误: declared SUDO_NOPASS 但远端要密码 (无 tty 无法提示 → no tty present);
        // 翻转成 sudo -S 两行喂法成功, 且翻转后的探针也按 SUDO_PASS 形式发 (否则指纹/回查全废)
        List<String> cmds = new ArrayList<>();
        List<String> stdins = new ArrayList<>();
        SshConnection conn = flipConn(cmds, stdins, List.of(
                new SshConnection.CommandResult(1, "", "sudo: no tty present and no askpass program specified", 5),
                okWrite()));

        TaskResult r = task(AccountType.SUDO_NOPASS, "sudoPwd").doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(bool(r, ChangePasswordTask.DATA_HASH_CHANGED)).isTrue();
        // 审计列保持 declared (登记值); 翻转事实只走日志
        assertThat(str(r, "executorType")).isEqualTo("SUDO_NOPASS");
        List<String> writeCmds = cmds.stream().filter(c -> c.contains("chpasswd")).toList();
        assertThat(writeCmds).containsExactly(
                "LC_ALL=C sudo LC_ALL=C chpasswd",
                "LC_ALL=C sudo -S LC_ALL=C chpasswd");
        assertThat(stdins.get(cmds.indexOf(writeCmds.get(1)))).isEqualTo("sudoPwd\nroot:Abcdef1234!x\n");
        // fpBefore 按 declared 免密形式 (翻转尚未发生); fpAfter 与 chage -l 必须是 -S 形式
        List<String> probeCmds = cmds.stream()
                .filter(c -> c.contains("getent shadow") || c.contains("chage -l")).toList();
        assertThat(probeCmds).hasSize(3);
        assertThat(probeCmds.get(0)).doesNotContain("sudo -S");
        assertThat(probeCmds.subList(1, probeCmds.size())).allMatch(c -> c.contains("sudo -S"));
    }

    @Test
    void flipRetryStillFails_reportsLastAttempt() {
        // 翻转①后仍失败: 以最后一次结果定性 (不循环, 不回退用第一次的错误文案)
        List<String> cmds = new ArrayList<>();
        List<String> stdins = new ArrayList<>();
        SshConnection conn = flipConn(cmds, stdins, List.of(
                new SshConnection.CommandResult(1, "", "chpasswd: line 1: missing new password", 5),
                new SshConnection.CommandResult(1, "", "user 'ghost' does not exist", 5)));

        TaskResult r = task(AccountType.SUDO_PASS, "sudoPwd").doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.COMMAND_FAILED);
        assertThat(r.failureReason()).contains("user 'ghost' does not exist");
        assertThat(cmds.stream().filter(c -> c.contains("chpasswd")).count()).isEqualTo(2);
    }

    @Test
    void sudoNopassDeclaredWithoutPassword_noFlip() {
        // executor 密码不可得: 翻转②无从构造两行喂法, 保持单次失败
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), any(), anyLong())).thenReturn(
                new SshConnection.CommandResult(1, "", "sudo: no tty present and no askpass program specified", 5));

        TaskResult r = new ChangePasswordTask(IDENTITY, ACCOUNT_ID, targetInfo(AccountType.SUDO_NOPASS, "exec-1"),
                false, NEW_PWD, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("chpasswd 失败");
        verify(conn, times(1)).exec(contains("chpasswd"), any(), anyLong());
    }

    // ============== 快速失败 (不建连 / 不 exec) ==============

    @Test
    void noOperator_failsWithoutAnyExec() {
        SshConnection conn = mock(SshConnection.class);

        TaskResult r = new ChangePasswordTask(IDENTITY, ACCOUNT_ID, targetInfo(AccountType.ROOT, null),
                true, NEW_PWD, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.NO_PRIVILEGED_ACCOUNT);
        verify(conn, never()).exec(anyString(), any(), anyLong());
    }

    @Test
    void missingNewPassword_failsWithoutAnyExec() {
        SshConnection conn = mock(SshConnection.class);

        TaskResult r = new ChangePasswordTask(IDENTITY, ACCOUNT_ID,
                targetInfo(AccountType.ROOT, null), false, null, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("新密码不可用");
        verify(conn, never()).exec(anyString(), any(), anyLong());
    }

    @Test
    void sudoPassExecutorWithoutPassword_failsWithoutAnyExec() {
        SshConnection conn = mock(SshConnection.class);

        TaskResult r = new ChangePasswordTask(IDENTITY, ACCOUNT_ID,
                targetInfo(AccountType.SUDO_PASS, "exec-1"), false, NEW_PWD, null).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.category()).contains(FailureCategory.AUTH_FAIL);
        verify(conn, never()).exec(anyString(), any(), anyLong());
    }

    // ============== 凭据降级 ==============

    @Test
    void fallbackIdentities_derivedFromChain() {
        ChangePasswordTask t = new ChangePasswordTask(IDENTITY, ACCOUNT_ID,
                targetInfoWith(AccountType.SUDO_PASS, "exec-1",
                        List.of(new FallbackExecutor("backup", AccountType.SUDO_PASS, "exec-2"))),
                false, NEW_PWD, "p");

        assertThat(t.fallbackIdentities())
                .containsExactly(new HostIdentity("10.0.0.1", "backup", 22));
    }

    @Test
    void executeAs_usesFallbackAccountType() {
        // 降级尝试: sudo 密码 = Pipeline 现取的候选账号登录密码, 命令前缀按候选类型构建
        SshConnection conn = conn(List.of("0123456789abcdef", "fedcba9876543210"),
                okWrite(), CHAGE_NEVER);
        ChangePasswordTask t = new ChangePasswordTask(IDENTITY, ACCOUNT_ID,
                targetInfoWith(AccountType.SUDO_PASS, "exec-1",
                        List.of(new FallbackExecutor("backup", AccountType.SUDO_NOPASS, "exec-2"))),
                false, NEW_PWD, null);

        TaskResult r = t.executeAs(conn, new HostIdentity("10.0.0.1", "backup", 22), "backupPwd");

        assertThat(r.success()).isTrue();
        assertThat(str(r, "executorAccountId")).isEqualTo("exec-2");
        assertThat(str(r, "executorType")).isEqualTo("SUDO_NOPASS");
    }

    @Test
    void executeAs_unknownCandidateFailsWithoutExec() {
        SshConnection conn = mock(SshConnection.class);

        TaskResult r = new ChangePasswordTask(IDENTITY, ACCOUNT_ID, targetInfo(AccountType.ROOT, null),
                false, NEW_PWD, null)
                .executeAs(conn, new HostIdentity("10.0.0.1", "stranger", 22), "p");

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("降级候选不在链内");
        verify(conn, never()).exec(anyString(), any(), anyLong());
    }

    // ============== helpers ==============

    private static ChangePasswordTask task(AccountType type, String sudoPassword) {
        return new ChangePasswordTask(IDENTITY, ACCOUNT_ID, targetInfo(type, "exec-1"),
                false, NEW_PWD, sudoPassword);
    }

    private static TargetInfo targetInfo(AccountType type, String executorAccountId) {
        return targetInfoWith(type, executorAccountId, List.of());
    }

    private static TargetInfo targetInfoWith(AccountType type, String executorAccountId,
                                             List<FallbackExecutor> fallbacks) {
        return new TargetInfo("root", type, executorAccountId,
                fallbacks, "oldCipher", Instant.ofEpochSecond(1787846656L), false);
    }

    /** {@code data(key)} 是泛型方法, 直接喂给 assertThat 会与 IntPredicate 重载歧义 — 显式类型化. */
    private static boolean bool(TaskResult r, String key) {
        return Boolean.TRUE.equals(r.data(key, Boolean.FALSE));
    }

    private static String str(TaskResult r, String key) {
        return r.data(key, null);
    }

    /**
     * 翻转测试专用连接: 捕获每次 exec 的命令与 stdin; chpasswd 按序消费 {@code chpasswdResults}
     * (耗尽后复用最后一个), 指纹前/后取不同哈希 (模拟改密成功), chage -l 返回 never, 时区 UTC.
     */
    private static SshConnection flipConn(List<String> cmds, List<String> stdins,
                                          List<SshConnection.CommandResult> chpasswdResults) {
        SshConnection conn = mock(SshConnection.class);
        AtomicInteger fpIndex = new AtomicInteger();
        AtomicInteger writeIndex = new AtomicInteger();
        when(conn.exec(anyString(), any(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            Object in = inv.getArgument(1);
            cmds.add(cmd);
            stdins.add(in == null ? null : in.toString());
            if (cmd.contains("getent shadow")) {
                int i = fpIndex.getAndIncrement();
                return new SshConnection.CommandResult(0,
                        (i == 0 ? "0123456789abcdef" : "fedcba9876543210") + "  -\n", "", 1);
            }
            if (cmd.contains("chpasswd")) {
                int i = writeIndex.getAndIncrement();
                return chpasswdResults.get(Math.min(i, chpasswdResults.size() - 1));
            }
            if (cmd.contains("chage -l")) {
                return new SshConnection.CommandResult(0, CHAGE_NEVER, "", 1);
            }
            if (cmd.contains("/etc/timezone")) {
                return new SshConnection.CommandResult(0, "UTC\n", "", 1);
            }
            return new SshConnection.CommandResult(1, "", "unexpected: " + cmd, 1);
        });
        return conn;
    }

    private static SshConnection.CommandResult okWrite() {
        return new SshConnection.CommandResult(0, "password for 'root' changed", "", 5);
    }

    /**
     * 按命令分流响应: 指纹命令按出现顺序取 {@code fingerprints} 里的值 (null = 指纹不可得).
     * <p>
     * 刻意按命令内容分流而不是按调用次数 —— 调用顺序若被改动, 测试会立刻失配而不是静默错配.
     */
    private static SshConnection conn(List<String> fingerprints,
                                      SshConnection.CommandResult writeResult,
                                      String chageStdout) {
        SshConnection conn = mock(SshConnection.class);
        AtomicInteger fpIndex = new AtomicInteger();
        List<String> copy = fingerprints;
        when(conn.exec(anyString(), any(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.contains("getent shadow")) {
                int i = fpIndex.getAndIncrement();
                if (i >= copy.size() || copy.get(i) == null) {
                    return new SshConnection.CommandResult(0, "", "", 1);
                }
                return new SshConnection.CommandResult(0, copy.get(i) + "  -\n", "", 1);
            }
            if (cmd.contains("chpasswd")) {
                return writeResult;
            }
            if (cmd.contains("chage -l")) {
                if (chageStdout == null) {
                    return new SshConnection.CommandResult(1, "", "chage: command not found", 1);
                }
                return new SshConnection.CommandResult(0, chageStdout, "", 1);
            }
            if (cmd.contains("/etc/timezone")) {
                return new SshConnection.CommandResult(0, "UTC\n", "", 1);
            }
            return new SshConnection.CommandResult(1, "", "unexpected: " + cmd, 1);
        });
        return conn;
    }
}
