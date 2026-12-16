package io.github.alablan.stoneplus.it.process.ssh;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.process.command.ProcessStopCommandBuilder;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopConfig;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopOperation;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 进程纳管 stop 命令链 + 探活判定 SSH IT (in-JVM sshd).
 * <p>
 * 改造 v4 (2026-10-26, JVM 驱动小命令循环): 验证停止流程在真实 SSH 通道下端到端 —
 * <ul>
 *     <li>信号命令 (TERM/KILL) 与探测命令逐条下发并被 sshd 命中 (拼接错误会 fallthrough 到 command-not-found)</li>
 *     <li>JVM 侧等死轮询复用 {@code ProcessHealthChecker.isAlive} (kill -0 + 僵尸检查, 走真实通道)</li>
 *     <li>probe 判定联动: 身份漂移 → 特征匹配 → REBIND (守护拉起) / ALIVE (没杀干净)</li>
 *     <li>探测短路 → STOP_ALREADY_DEAD</li>
 * </ul>
 * <p>
 * <strong>观察窗口说明</strong>: 死后多轮观察 (默认 20s) 由停止任务内轮询承担, 本 IT 用例
 * 全部为「第一轮即命中」路径 (REBIND / ALIVE / 短路), 不烧观察窗口; 多轮 FAILED→STOPPED /
 * FAILED→REBIND 由 {@code ProcessStopVerificationTest} 单测覆盖 (可注入短窗口).
 * 2026-09-04 观察选项: {@code noObserve_zombieDeadNoCandidate_marksStoppedImmediately} 验证
 * reviveWatchSeconds=0 (不观察) 的 SSH 端到端 — 僵尸 + 0 候选 → 单轮裁决立即 STOPPED 且不烧观察窗.
 * <p>
 * <strong>stub 约束</strong>: {@code CannedCommands} 按命令字符串精确匹配且不支持按次数区分,
 * 而 doExecute 探测与 probe 内部 {@code kill -0} 是同一字符串 — 因此统一 stub 为 ALIVE,
 * 让 probe 走「身份漂移 (ps user 不符) → 特征匹配」分支来触发 FAILED / REBIND 判定
 * (身份漂移与"PID 死"在 probe 里走同一 matchBranch, 语义等价).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {"stone-plus.process.stop-grace-sec=1",
        "stone-plus.process.kill-wait-sec=0"})
class ProcessStopSshIT extends IntegrationTestBase {

    @Autowired
    private ProcessManagedMapper processManagedMapper;
    @Autowired
    private ProcessStopOperation stopOperation;

    private static final int PID = 12345;
    private static final List<String> PATTERNS = List.of("java", "-jar");
    private static final String KILL_ZERO = "kill -0 " + PID + " 2>/dev/null && echo ALIVE || echo DEAD";
    private static final String TERM_CMD =
            ProcessStopCommandBuilder.buildTermSignalCommand(PID, PID);
    private static final String KILL_CMD =
            ProcessStopCommandBuilder.buildKillSignalCommand(PID, PID);
    private static final String PGID_CMD = "ps -o pgid= -p " + PID + " 2>/dev/null";
    private static final String PS_USER_CMD = "ps -o user= -p " + PID + " 2>/dev/null";
    private static final String PROC_STAT_CMD = "ps -o stat= -p " + PID + " 2>/dev/null";
    private static final String MATCH_CMD = ProcessMatchCommandBuilder.buildMatchCommand(PATTERNS);
    private static final String ONE_CANDIDATE_PS =
            "23456\t1\troot\t/opt/myapp\tThu Mar 27 10:23:00 2025\t01:23\tjava -jar myapp.jar\n";

    // ============== 守护拉起: probe 漂移 → 特征匹配 1 候选 → REBIND → STOP_VERIFY_FAILED ==============

    @Test
    void gracefulStop_probeDriftOneCandidate_marksVerifyFailed() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), PID, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(KILL_ZERO, "ALIVE\n")
                .onOk(PROC_STAT_CMD, "S\n")                 // 僵尸检查 (2026-09-04): 非 Z → 存活
                .onOk(PGID_CMD, PID + "\n")
                .onOk(TERM_CMD, "killed-done\n")             // v4: TERM 信号命令 (PGID==PID 组信号)
                .onOk(KILL_CMD, "killed-done\n")             // 宽限到点升级 KILL (graceSec=1 仍活)
                .onOk(PS_USER_CMD, "someone-else\n")        // 身份漂移 → matchBranch
                .onOk(MATCH_CMD, ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")  // 1 候选 = 被拉起
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        TaskResult r = executeStop(entity, false);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED.name());
        assertThat(data.get("newPid")).isEqualTo(23456);    // 守护拉起的新 PID
        assertThat(data.get("matchCount")).isEqualTo(1);
        assertThat((String) data.get("message")).contains("守护拉起");
    }

    // ============== ALIVE 路径: 没杀干净 → STOP_TIMEOUT ==============

    @Test
    void forceStop_probeAlive_marksTimeout() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), PID, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(KILL_ZERO, "ALIVE\n")
                .onOk(PROC_STAT_CMD, "S\n")                 // 僵尸检查: 非 Z → 存活 → ALIVE → STOP_TIMEOUT
                .onOk(PGID_CMD, PID + "\n")
                .onOk(KILL_CMD, "killed-done\n")             // v4: 强制 = 直接 KILL 信号命令
                .onOk(PS_USER_CMD, "root\n")                // 身份一致 → 保守健康 → ALIVE
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        TaskResult r = executeStop(entity, true);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("超时");       // ResultHandler 按 reason 落 STOP_TIMEOUT
    }

    // ============== 观察选项: reviveWatchSeconds=0 (不观察 = 单轮裁决, 2026-09-04 提案) ==============

    @Test
    void noObserve_zombieDeadNoCandidate_marksStoppedImmediately() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), PID, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(KILL_ZERO, "ALIVE\n")
                .onOk(PROC_STAT_CMD, "Z\n")                 // 僵尸: kill -0 恒真但 stat Z → 视同死 (2026-09-04 fc61a95)
                .onOk(PGID_CMD, PID + "\n")
                .onOk(TERM_CMD, "killed-done\n")             // v4: TERM 信号命令; 僵尸 → isAlive=false 不升级
                .onOk(MATCH_CMD, ProcessMatchCommandBuilder.DONE_MARKER + "\n")  // 0 候选 → probe FAILED
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        long start = System.nanoTime();
        TaskResult r = executeStop(entity, false, 0);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        // 单轮裁决: 首轮 死+0候选 → 立即 STOPPED (僵尸场景秒级诚实停止, 提案 §5.2)
        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOPPED_BY_USER.name());
        assertThat((String) r.data().get("message")).contains("未观察守护拉起");
        // 锁「不烧观察窗」: 若退化回固定 20s 窗口, 此断言会失败 (2026-09-04 提案 §4)
        assertThat(elapsedMs).isLessThan(15_000);
    }

    // ============== 短路: 探测已死 → STOP_ALREADY_DEAD ==============

    @Test
    void stop_pidAlreadyDead_shortCircuits() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), PID, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(KILL_ZERO, "DEAD\n")
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        TaskResult r = executeStop(entity, false);

        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.STOP_ALREADY_DEAD.name());
    }

    // ============== helper ==============

    /** 手动建连接跑 stop task (in-JVM sshd), 返回 TaskResult; reviveWatchSeconds 走后端缺省路径 */
    private TaskResult executeStop(ProcessManaged entity, boolean force) {
        return executeStop(entity, force, null);
    }

    /**
     * 手动建连接跑 stop task (in-JVM sshd), 返回 TaskResult.
     *
     * @param reviveWatchSeconds 拉起观察窗选项 (null=缺省观察 20s / 0=不观察单轮裁决)
     */
    private TaskResult executeStop(ProcessManaged entity, boolean force, Integer reviveWatchSeconds) {
        HostIdentity identity = new HostIdentity("127.0.0.1", "testuser", EmbeddedSshdExtension.port());
        ProcessStopConfig config = new ProcessStopConfig();
        config.setProcessId(entity.getId());
        config.setForce(force);
        config.setReviveWatchSeconds(reviveWatchSeconds);
        try (SshConnection conn = new JschSshConnection(identity, EmbeddedSshdExtension.password())) {
            return stopOperation.createTask(identity, config).execute(conn);
        }
    }

    private void makeActive(String id, int pid, String user, Instant startTime) {
        ProcessManaged raw = processManagedService.getById(id);
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(pid);
        raw.setProcessUser(user);
        raw.setProcessStartTime(startTime);
        processManagedMapper.updateById(raw);
    }

    private ProcessManaged createDraft(Host host, HostAccount account) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName("myapp");
        entity.setEntryMode(ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/myapp");
        entity.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        return processManagedService.create(entity);
    }
}
