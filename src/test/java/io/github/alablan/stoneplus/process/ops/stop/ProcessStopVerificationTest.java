package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopOperation.ProcessStopTask;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker.HealthCheckOutcome;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker.HealthStatus;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshException;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 停止阶段单元测试 (v5, 2026-11-27 KILL 后等死).
 * <p>
 * mock SshConnection + ProcessHealthChecker, 不连真机. 覆盖:
 * 优雅 (TERM → JVM isAlive 轮询 → 未死升级 KILL+等死) / 强制 (直接 KILL+等死) /
 * 自定义脚本 (heredoc + 脚本后升级) / 死后多轮观察
 * (FAILED/REBIND/DRIFT_MULTI/ALIVE/异常五路) / 单轮裁决 (reviveWatchMs=0
 * do-while 红线) / KILL 后等死 (v5: 耗尽判 ALIVE 终局 / 快死首轮即出) /
 * PGID 降级 / 信号命令异常探测兜底.
 */
@ExtendWith(MockitoExtension.class)
class ProcessStopVerificationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final int OLD_PID = 12345;
    private static final List<String> PATTERNS = List.of("java", "-jar");
    private static final String ALIVE_PROBE = "kill -0 " + OLD_PID + " 2>/dev/null && echo ALIVE || echo DEAD";

    // ============== 停止成功 (probe FAILED = 死 + 0 候选) ==============

    @Test
    void gracefulStop_diesWithinGrace_marksStopped() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        // JVM 等死轮询: TERM 后第一轮即确认死亡 → 不升级 KILL
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        // v4: TERM 组信号命令 (PGID==PID), 无远端 while 循环, 死亡期内无升级 KILL
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -TERM -" + OLD_PID + " 2>/dev/null || true")),
                isNull(), anyLong());
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("kill -KILL")),
                isNull(), anyLong());
        verify(hc, atLeast(1)).isAlive(any(), anyInt());
    }

    @Test
    void gracefulGraceTimeout_stillAlive_upgradesKill() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        // 宽限到点仍存活 (graceSec=1 单轮即到点) → 升级 KILL
        when(hc.isAlive(any(), anyInt())).thenReturn(true);

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -KILL -" + OLD_PID + " 2>/dev/null || true")),
                isNull(), anyLong());
    }

    @Test
    void forceStop_directKill_marksForceStopped() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));

        TaskResult r = task(true, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_FORCE.name());
        // 强制: 直接 KILL 组信号, 无 TERM, 无等死轮询
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -KILL -" + OLD_PID + " 2>/dev/null || true")),
                isNull(), anyLong());
        verify(conn, never()).exec(argThat(c -> c != null && c.contains("kill -TERM")),
                isNull(), anyLong());
    }

    @Test
    void customStopScript_executed_upgradeWhenStillAlive() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("script-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(true);

        ProcessManaged p = managed();
        p.setExecStop("bin/stop.sh");
        TaskResult r = new ProcessStopTask(IDENTITY, p, false, hc, 1, 0).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        // 自定义脚本: heredoc 落地 + cd 部署目录 + bash -lc; 不再内联升级 (升级在 JVM 侧)
        verify(conn).exec(argThat(c -> c != null
                        && c.contains("cat > /tmp/sp_stop_")
                        && c.contains(". $HOME/.bashrc")
                        && c.contains("bin/stop.sh")
                        && c.contains("cd /opt/myapp")
                        && c.contains("bash -lc /tmp/sp_stop_")
                        && c.contains("rm -f /tmp/sp_stop_")
                        && !c.contains("kill -KILL")),
                isNull(), anyLong());
        // 脚本后仍存活 → JVM 侧升级 KILL
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -KILL -" + OLD_PID + " 2>/dev/null || true")),
                isNull(), anyLong());
    }

    // ============== 死后多轮观察 (v3 自包含确认, 行为不变) ==============

    @Test
    void stop_probeFirstFailedThenRebind_marksVerifyFailed() {
        // 死后第一轮未见拉起 (FAILED) → 第二轮发现被守护拉起 (REBIND) → STOP_VERIFY_FAILED
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessCandidate winner = new ProcessCandidate(8888, 1, "root", "/opt/myapp", null,
                "10:24", "00:05", "java -jar myapp.jar");
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(hc.isAlive(any(), anyInt())).thenReturn(false);
        when(hc.probe(any(), any()))
                .thenReturn(HealthCheckOutcome.of(HealthStatus.FAILED, "暂未见拉起"))
                .thenReturn(new HealthCheckOutcome(HealthStatus.REBIND, 1, winner, null, "被拉起"));

        TaskResult r = task(false, hc, 100, 1).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("newPid")).isEqualTo(8888);
        assertThat((String) data.get("message")).contains("守护拉起");
        // 至少轮询了两轮 (第一轮 FAILED 后继续观察)
        verify(hc, atLeast(2)).probe(any(), any());
    }

    @Test
    void stop_probeAllFailed_marksStoppedAfterWindow() {
        // 全程 FAILED (死+0候选) → 观察窗口结束确认停止
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc, 1, 0).doExecute(conn);  // 窗口 1ms → 一轮后立即结束

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        assertThat(r.data().get("pid")).isEqualTo(OLD_PID);
    }

    @Test
    void stop_probeFirstAlive_marksTimeoutImmediately() {
        // 第一轮 ALIVE (没杀干净) → 立即 STOP_TIMEOUT, 不烧观察窗口
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.ALIVE, -1, null, null, "还活着"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc, 100, 1).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("超时");
    }

    // ============== 观察选项: windowMs=0 (不观察 = 单轮裁决, 2026-09-04) ==============

    @Test
    void stop_noObserve_firstProbeFailed_marksStoppedImmediately() {
        // §2.2 红线锁: do-while 保证首轮 probe 必跑 — "不观察" ≠ 零验证。
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc, 0, 2000).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        // message 注明未观察守护拉起 (进 last_change_message, 提示可用特征匹配核实)
        assertThat((String) r.data().get("message"))
                .contains("未观察守护拉起")
                .contains("特征匹配");
        // 单轮裁决: probe 恰好一次, 不 sleep 进下一轮, 秒级返回
        verify(hc, times(1)).probe(any(), any());
    }

    @Test
    void stop_noObserve_firstProbeRebind_marksVerifyFailed() {
        // 只砍时间窗, 砍不掉首轮验证: 立即拉起 (候选=1) 首轮就被 matchBranch 发现并告警
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessCandidate winner = new ProcessCandidate(8888, 1, "root", "/opt/myapp", null,
                "10:24", "00:05", "java -jar myapp.jar");
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.REBIND, 1, winner, null, "被拉起"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc, 0, 2000).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("newPid")).isEqualTo(8888);
    }

    @Test
    void stop_noObserve_firstProbeAlive_marksTimeout() {
        // "不观察"也拦不住"没杀干净": 首轮 ALIVE → STOP_TIMEOUT (与观察模式一致)
        // force=true: 直接 KILL, 无等死轮询 → 不 stub isAlive
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.ALIVE, -1, null, null, "还活着"));

        TaskResult r = task(true, hc, 0, 2000).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("超时");
    }

    // ============== 守护拉起 (probe REBIND / DRIFT_MULTI) ==============

    @Test
    void stop_resurrectedByDaemon_probeRebind_marksVerifyFailed() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessCandidate winner = new ProcessCandidate(8888, 1, "root", "/opt/myapp", null,
                "10:24", "00:05", "java -jar myapp.jar");
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.REBIND, 1, winner, null, "被拉起"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("pid")).isEqualTo(OLD_PID);
        assertThat(data.get("newPid")).isEqualTo(8888);
        assertThat(data.get("matchCount")).isEqualTo(1);
        // 告警文案: 中文标点 + 原 PID → 新 PID 对比 + 守护提示
        assertThat((String) data.get("message"))
                .contains("停止未生效")
                .contains("原 PID " + OLD_PID)
                .contains("新 PID 8888")
                .contains("→")
                .contains("systemctl");
    }

    @Test
    void stop_multipleCandidates_probeDriftMulti_marksVerifyFailedNoNewPid() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.DRIFT_MULTI, 2, null, null, "多候选"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc).doExecute(conn);

        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("matchCount")).isEqualTo(2);
        assertThat(data.get("newPid")).isNull();  // 候选≠1 → 不更新 mainPid
        assertThat((String) data.get("message")).contains("2 个进程");
    }

    // ============== 停止失败 / 未确认 ==============

    @Test
    void stop_probeAlive_marksTimeout() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(
                new HealthCheckOutcome(HealthStatus.ALIVE, -1, null, null, "还活着"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc).doExecute(conn);

        // KILL 都没杀干净 → fail; ResultHandler 按 reason 含"超时"落 STOP_TIMEOUT
        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("超时");
    }

    @Test
    void stop_probeException_keepsActivePendingProbe() {
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(hc.isAlive(any(), anyInt())).thenReturn(false);
        when(hc.probe(any(), any())).thenThrow(
                new BusinessException(ResultCode.HOST_EXEC_FAILED, "探活命令执行失败"));

        TaskResult r = task(false, hc).doExecute(conn);

        // 未确认 → 保持 ACTIVE + STOP_VERIFY_FAILED（观察异常，请人工确认）
        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat((String) data.get("message")).contains("未完成");
    }

    // ============== 边界: 进程已死 / PGID 降级 ==============

    @Test
    void stop_pidAlreadyDead_doesNotRunChainOrProbe() {
        SshConnection conn = connWith("DEAD\n", "12345\n", ok("done\n"));
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOP_ALREADY_DEAD.name());
        verify(conn).exec(eq(ALIVE_PROBE), isNull(), anyLong());
        verify(hc, never()).probe(any(), any());
        verify(hc, never()).isAlive(any(), anyInt());
    }

    @Test
    void stop_notGroupLeader_degradeToSinglePidSignals() {
        // PGID=9999 ≠ PID=12345 → 单进程信号 (无负号), 不误杀同组其它进程
        SshConnection conn = connWith("ALIVE\n", "9999\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        verify(conn).exec(argThat(c -> c != null
                        && c.equals("kill -TERM " + OLD_PID + " 2>/dev/null || true")),
                isNull(), anyLong());
    }

    // ============== 信号命令异常兜底 (探测 → 升级 → 探活) ==============

    @Test
    void stop_signalExecException_processDead_marksStopped() {
        // 信号命令 exec 抛异常 → 兜底探测发现已死 → 探活判定 → 真停止 (不直接判失败)
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.startsWith("kill -0 ")) return ok("ALIVE\n");
            if (cmd.startsWith("ps -o pgid= ")) return ok("12345\n");
            throw new SshException("命令执行超时: " + cmd);  // kill -TERM 断通道
        });
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(false);  // 兜底探测: 已死

        TaskResult r = task(false, hc).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
    }

    // ============== v5: KILL 后等死 (2026-11-27) ==============

    @Test
    void forceStop_killWaitFirstDeadThenProbe_marksStopped() {
        // 竞态修复核心用例 (2026-11-27): KILL 后首轮 isAlive 仍真 (退出清理窗),
        // 次轮死透 → 进观察 → STOPPED. v4 行为 (立即 probe) 会假判 STOP_TIMEOUT.
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        // KILL 等死: 首轮活 (退出清理窗) → sleep 后次轮死透
        when(hc.isAlive(any(), anyInt())).thenReturn(true, false);

        TaskResult r = forceTaskWithKillWait(hc, 1).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_FORCE.name());
   }

    @Test
    void forceStop_killWaitExhausted_marksAliveTimeout() {
        // 等死预算耗尽仍活 (D 状态等杀不动) → ALIVE 真失败, 不进观察 (probe 零调用)
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);  // probe 不 stub — 本用例断言 probe 零调用
        when(hc.isAlive(any(), anyInt())).thenReturn(true);   // 恒活

        TaskResult r = forceTaskWithKillWait(hc, 1).doExecute(conn);   // killWaitSec=1

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("超时");
        verify(hc, never()).probe(any(), any());   // 不进观察: probe 零调用
    }

    @Test
    void forceStop_killWaitZero_immediatelyProbe() {
        // killWaitSec=0 (禁用等死) → 保持 v4 行为: 发完 KILL 立即 probe
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));

        TaskResult r = task(true, hc).doExecute(conn);   // 默认 helper killWaitSec=0

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_FORCE.name());
        verify(hc, atLeast(1)).probe(any(), any());
        verify(hc, never()).isAlive(any(), anyInt());   // 无等死轮询
    }

    @Test
    void forceStop_killWaitFirstProbeAliveSecondDead_marksStopped() {
        // v5 语义链完整验证: KILL → 等死 (活→死) → 死后观察首轮 ALIVE 是真残留?
        // 不 — 等死后才进观察, 观察首轮 probe 走 FAILED → STOPPED
        SshConnection conn = connWith("ALIVE\n", "12345\n", ok("killed-done\n"));
        ProcessHealthChecker hc = healthChecker(HealthCheckOutcome.of(HealthStatus.FAILED, "死"));
        when(hc.isAlive(any(), anyInt())).thenReturn(true, true, false);  // 等 2 轮死透

        TaskResult r = forceTaskWithKillWait(hc, 1).doExecute(conn);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_FORCE.name());
        verify(hc, atLeast(3)).isAlive(any(), anyInt());
   }

    /** 自定义 killWaitSec 的 force 任务 (等死用例专用; watchMs=1/poll=0 免观察烧时) */
    private static ProcessStopTask forceTaskWithKillWait(ProcessHealthChecker hc, int killWaitSec) {
        return new ProcessStopTask(IDENTITY, managed(), true, hc,
                new ProcessStopSupport.StopTuning(1, 0, 5_000L, 1, 45_000L,
                        killWaitSec, 50L));
    }

    // ============== helper ==============

    /** 普通连接 mock: 探测 ALIVE/DEAD + PGID + 信号/脚本结果按命令分发 */
    private static SshConnection connWith(String probeOut, String pgidOut, SshConnection.CommandResult chainResult) {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.startsWith("kill -0 ")) return ok(probeOut);
            if (cmd.startsWith("ps -o pgid= ")) return ok(pgidOut);
            return chainResult;
        });
        return conn;
    }

    private static ProcessHealthChecker healthChecker(HealthCheckOutcome outcome) {
        ProcessHealthChecker hc = mock(ProcessHealthChecker.class);
        when(hc.probe(any(), any())).thenReturn(outcome);
        return hc;
    }

    private static SshConnection.CommandResult ok(String stdout) {
        return new SshConnection.CommandResult(0, stdout, "", 10);
    }

    private static SshConnection.CommandResult fail(int exit, String stderr) {
        return new SshConnection.CommandResult(exit, "", stderr, 10);
    }

    /** 构造 stop 任务 — 默认注入 reviveWatchMs=1 / pollMs=0 / killWaitSec=0 (免等死烧时, 单测秒回) */
    private static ProcessStopTask task(boolean force, ProcessHealthChecker hc) {
        return new ProcessStopTask(IDENTITY, managed(), force, hc, 1, 0);
    }

    /** 测试用: 自定义观察窗口/轮询间隔 (多轮用例) */
    private static ProcessStopTask task(boolean force, ProcessHealthChecker hc, long windowMs, long pollMs) {
        return new ProcessStopTask(IDENTITY, managed(), force, hc, windowMs, pollMs);
    }

    private static ProcessManaged managed() {
        ProcessManaged p = new ProcessManaged();
        p.setId("process-1");
        p.setHostId("host-1");
        p.setAccountId("account-1");
        p.setName("myapp");
        p.setEntryMode(ProcessEntryMode.RUNNING);
        p.setDeployPath("/opt/myapp");
        p.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        p.setMainPid(OLD_PID);
        return p;
    }
}
