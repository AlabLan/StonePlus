package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation.ProcessRestartTask;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker.HealthCheckOutcome;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker.HealthStatus;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 进程纳管 restart 单元测试 (mock SshConnection + ProcessPatternMatcher +
 * ProcessHealthChecker, 不连真机).
 * <p>
 * v4 双 outcome (2026-10-26): stop 阶段走 {@code ProcessStopSupport} 完整实现
 * (与 processStop 同一实现), 结局未确认 (ALIVE/REBIND/UNVERIFIABLE) 时
 * <strong>中止 start 并独立回显</strong>; 已确认停止 (STOPPED/ALREADY_DEAD) 才进 start.
 * 覆盖: 状态校验 / stop 结局路由 (5 态) / 强制重启 / start 预匹配短路 / 多轮轮询 / 超时.
 */
@ExtendWith(MockitoExtension.class)
class ProcessRestartVerificationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final int PID = 12345;
    private static final List<String> PATTERNS = List.of("java", "-jar");
    private static final ProcessCandidate WINNER = new ProcessCandidate(PID, 0, "root", "/opt/myapp",
            "/opt/myapp", "10:24", "00:05", "java -jar myapp.jar");
    private static final ProcessCandidate.Meta META = new ProcessCandidate.Meta("root", "/opt/myapp",
            Instant.ofEpochSecond(1787846656L), "java -jar myapp.jar");

    // ============== 起点状态校验 ==============

    @Test
    void notRestartableState_returnsFail() {
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        ProcessManaged p = managed();
        p.setBusinessState(ProcessBusinessState.DRAFT);

        TaskResult r = new ProcessRestartTask(IDENTITY, p, matcher, hc, 1, 0).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("不允许重启");
        verify(matcher, never()).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    // ============== stop 阶段: 已确认停止 → 进 start ==============

    @Test
    void stopAlive_diesWithinGrace_proceedsToStart() {
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        // JVM 等死轮询: TERM 后第一轮确认死亡
        when(hc.isAlive(any(), anyInt())).thenReturn(false);
        // start 阶段: 预匹配=0 → exec → 第一轮轮询=1
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(PID)))
                .thenReturn(META);

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        // stop 阶段: TERM 组信号 (PGID==PID), 死亡期内无升级 KILL
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -TERM -" + PID + " 2>/dev/null || true")),
                isNull(), anyLong());
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("kill -KILL")),
                isNull(), anyLong());
    }

    @Test
    void stopAlive_graceTimeout_upgradesKillThenStart() {
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(true);  // 宽限到点仍活 → 升级 KILL
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(PID)))
                .thenReturn(META);

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -KILL -" + PID + " 2>/dev/null || true")),
                isNull(), anyLong());
    }

    @Test
    void stopAlive_notGroupLeader_degradeSinglePidSignal() {
        SshConnection conn = connWith("ALIVE\n", "9999\n");  // PGID≠PID → 单进程信号
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        TaskResult r = task(matcher, hc, 1, 0).doExecute(conn);

        // start 全程 0 候选 → 超时 FAILED; 单进程信号语义通过 verify 验证
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -TERM " + PID + " 2>/dev/null || true")),
                isNull(), anyLong());
    }

    @Test
    void forceRestart_directKill_noTerm() {
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(PID)))
                .thenReturn(META);

        TaskResult r = forceTask(matcher, hc).doExecute(conn);

        // 强制重启: 直接 KILL 组信号, 无 TERM 无等死轮询, start 照常
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -KILL -" + PID + " 2>/dev/null || true")),
                isNull(), anyLong());
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("kill -TERM")),
                isNull(), anyLong());
        verify(hc, never()).isAlive(any(), anyInt());
    }

    @Test
    void stopAlreadyDead_skipsStopChain_directlyStart() {
        SshConnection conn = connWith("DEAD\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);  // 已死短路: hc 不会被碰
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        TaskResult r = task(matcher, hc, 1, 0).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        // 已死 → 不跑信号命令
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("kill -TERM")),
                isNull(), anyLong());
    }

    // ============== stop 结局未确认 → 中止 start (v4 双 outcome 核心) ==============

    @Test
    void stopAlive_stillAliveAfterChain_abortsStart_stopTimeout() {
        // 杀不掉 (KILL 后仍存活) → 中止 start, 独立落 STOP_TIMEOUT (不再靠预匹配倒推)
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.ALIVE, -1, null, null, "还活着"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_TIMEOUT.name());
        assertThat((String) data.get("message")).contains("重启中止").contains("停止未生效");
        // start 阶段被中止 — match 一次都没跑
        verify(matcher, never()).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    @Test
    void stopAlive_respawnedByDaemon_abortsStart_verifyFailed() {
        // 被守护拉起 → 中止 start, 保持 ACTIVE ± 换绑 (ResultHandler 落 applyStopVerifiedFailed)
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessCandidate winner = new ProcessCandidate(8888, 1, "root", "/opt/myapp", null,
                "10:24", "00:05", "java -jar myapp.jar");
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.REBIND, 1, winner, null, "被拉起"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("newPid")).isEqualTo(8888);
        verify(matcher, never()).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    @Test
    void stopProbeException_abortsStart_unverifiable() {
        // 观察异常 → UNVERIFIABLE → 中止 start (保守, 不盲启)
        SshConnection conn = connWith("ALIVE\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(hc.isAlive(any(), anyInt())).thenReturn(false);
        when(hc.probe(any(), any())).thenThrow(
                new io.github.alablan.stoneplus.common.exception.BusinessException(
                        io.github.alablan.stoneplus.common.response.ResultCode.HOST_EXEC_FAILED,
                        "探活命令执行失败"));

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat((String) data.get("message")).contains("重启中止").contains("未完成");
        verify(matcher, never()).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    // ============== start 阶段 (委托 ProcessStartSupport) ==============

    @Test
    void startPreMatchOne_returnsReadyWithoutStartCommand() {
        SshConnection conn = connWith("DEAD\n", PID + "\n");  // 旧进程已死 → 跳过 stop
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        // 预匹配=1 (进程其实已在运行, 如守护拉起) → READY, 不跑 start 命令
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(PID)))
                .thenReturn(META);

        TaskResult r = task(matcher, hc, 1, 0).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_PRE_MATCH_READY.name());
        assertThat(r.data().get("preMatch")).isEqualTo(true);
        // 无 exec_start 命令 (仅 kill -0 探测命令)
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("setsid")), isNull(), anyLong());
    }

    @Test
    void startPollFirstRoundOne_returnsActiveAutoBind() {
        SshConnection conn = connWith("DEAD\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())           // 预匹配=0
                .thenReturn(List.of(WINNER));    // 第一轮轮询=1
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(PID)))
                .thenReturn(META);

        TaskResult r = task(matcher, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        assertThat(r.data().get("preMatch")).isNull();  // 非预匹配
    }

    @Test
    void startWindowExhausted_returnsTimeoutFailed() {
        SshConnection conn = connWith("DEAD\n", PID + "\n");
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        TaskResult r = task(matcher, hc, 1, 0).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat(r.data().get("matchCount")).isEqualTo(0);
    }

    // ============== helper ==============

    private static SshConnection.CommandResult ok(String stdout) {
        return new SshConnection.CommandResult(0, stdout, "", 10);
    }

    /** 连接 mock: 探测 ALIVE/DEAD + PGID + 信号命令返回 ok */
    private static SshConnection connWith(String probeOut, String pgidOut) {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.startsWith("kill -0 ")) return ok(probeOut);
            if (cmd.startsWith("ps -o pgid= ")) return ok(pgidOut);
            return ok("done\n");  // 信号命令 / start 命令
        });
        return conn;
    }

    private static ProcessHealthChecker healthChecker(HealthCheckOutcome outcome) {
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(hc.probe(any(), any())).thenReturn(outcome);
        return hc;
    }

    /** 默认任务: start 窗口 1ms/0ms; stop 观察窗 0 (单轮裁决) */
    private static ProcessRestartTask task(ProcessPatternMatcher matcher, ProcessHealthChecker hc) {
        return new ProcessRestartTask(IDENTITY, managed(), matcher, hc, 1, 0);
    }

    /** 自定义 start 窗口/间隔 */
    private static ProcessRestartTask task(ProcessPatternMatcher matcher, ProcessHealthChecker hc,
                                           long windowMs, long pollMs) {
        return new ProcessRestartTask(IDENTITY, managed(), matcher, hc, windowMs, pollMs);
    }

    /** 强制重启任务 (stop 阶段直接 KILL; killWaitSec=0 免等死烧时) */
    private static ProcessRestartTask forceTask(ProcessPatternMatcher matcher, ProcessHealthChecker hc) {
        return new ProcessRestartTask(IDENTITY, managed(), matcher, hc, false, true,
                new io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopTuning(
                        0, 0, 5_000L, 1, 45_000L, 0, 50L),
                1, 0, io.github.alablan.stoneplus.process.ops.start.ProcessStartSupport.EXEC_START_TIMEOUT_MS);
    }

    private static ProcessManaged managed() {
        ProcessManaged p = new ProcessManaged();
        p.setId("process-1");
        p.setHostId("host-1");
        p.setAccountId("account-1");
        p.setName("myapp");
        p.setEntryMode(ProcessEntryMode.PENDING);
        p.setDeployPath("/opt/myapp");
        p.setExecStart("java -jar myapp.jar");
        p.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        p.setMainPid(PID);
        return p;
    }
}
