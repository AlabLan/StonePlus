package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartSupport;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopOutcome;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopTuning;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 进程纳管 restart op.
 * <p>
 * 改造 v4 (2026-10-26, 双 outcome): 同一 Task 内串行 <strong>stop 阶段 (完整 Support 实现)
 * + start 阶段 (ProcessStartSupport)</strong>:
 * <ol>
 *     <li><b>stop 阶段</b>: 委托 {@link ProcessStopSupport#run} — 与 processStop op
 *     <strong>同一实现</strong> (kill -0 探测 + PGID → 信号/自定义脚本 → JVM 等死轮询/升级 KILL →
 *     单轮死后观察确认). 观察窗默认 {@code restart-observe-seconds=0} (单轮裁决:
 *     首轮 probe 必跑 = 死确认 + 立即拉起检测), 不付双份 20s 等待 — 完整死亡确认由
 *     start 阶段预匹配兜底. force=true 直接 KILL (强制重启).</li>
 *     <li><b>stop 结局独立回显 (v4 核心变化)</b>: ALIVE / REBIND / DRIFT_MULTI /
 *     UNVERIFIABLE 时<strong>中止 start</strong>, 以 data.code (STOP_TIMEOUT /
 *     STOP_VERIFY_FAILED) 独立落库 — 不再像旧版 stopPhase 那样吞错后靠 start
 *     预匹配倒推 (旧版"分不清是停止还是启动阶段的锅"的病灶).</li>
 *     <li><b>start 阶段</b>: 委托 {@link ProcessStartSupport#run} (预匹配 + exec +
 *     多轮轮询), 与 {@code processStart} 行为完全一致 (v4: exec 异常也走观察兜底).</li>
 * </ol>
 * <p>
 * 无死后完整观察的取舍 (与 v2 一致): 旧进程死没死由 stop 阶段单轮确认 + start 预匹配
 * 双重把关; 怀疑守护拉起的场景调大 {@code restart-observe-seconds} (如 20).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessRestartOperation implements SshOperation<ProcessRestartConfig, OperationSummary> {

    private final ProcessManagedMapper processMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessHealthChecker healthChecker;
    private final ProcessRestartTargetResolver targetResolver;
    private final ProcessRestartResultHandler resultHandler;
    private final io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter processOpItemWriter;
    private final StonePlusProperties properties;

    @Override
    public String name() {
        return "processRestart";
    }

    @Override
    public String description() {
        return "进程纳管 — 重启 (stop 阶段单轮死确认 + start 阶段, 双 outcome 独立回显)";
    }

    @Override
    public Class<ProcessRestartConfig> configType() {
        return ProcessRestartConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessRestartTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessRestartConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessRestartConfig> itemWriter() {
        // 三个 process op 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessRestartConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessRestartConfig config) {
        ProcessManaged process = processMapper.selectById(config.getProcessId());
        if (process == null) {
            throw new IllegalStateException("process_managed 不存在: " + config.getProcessId());
        }
        HostAccount account = accountMapper.selectById(process.getAccountId());
        var pc = properties.getProcess();
        int graceSec = pc.getStopGraceSec();
        StopTuning stopTuning = new StopTuning(
                pc.getRestartReviveWatchSeconds() * 1000L,
                pc.getMatchPollInterval().toMillis(),
                pc.getProbeTimeout().toMillis(),
                graceSec,
                graceSec * 1000L + 15_000L,
                pc.getKillWaitSec(),
                pc.getWaitPollMs().toMillis());
        return new ProcessRestartTask(identity, process, patternMatcher, healthChecker,
                config.isDebug(), config.isForce(), stopTuning,
                pc.getMatchWindow().toMillis(), pc.getMatchPollInterval().toMillis(),
                pc.getExecStartTimeout().toMillis());
    }

    /**
     * ProcessRestart 单台任务.
     */
    static class ProcessRestartTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final ProcessManaged process;
        private final ProcessPatternMatcher patternMatcher;
        private final ProcessHealthChecker healthChecker;
        /** start 阶段调试启动模式 (config 透传) */
        private final boolean debugStart;
        /** 强制重启 (config 透传) — stop 阶段直接 KILL */
        private final boolean force;
        /** stop 阶段调参 (观察窗默认单轮裁决 / 轮询间隔 / 探测超时 / 宽限 / 脚本超时) */
        private final StopTuning stopTuning;
        /** start 阶段特征匹配轮询总窗口 (ms) — 透传给 ProcessStartSupport */
        private final long windowMs;
        /** start 阶段特征匹配轮询间隔 (ms) */
        private final long pollMs;
        /** exec_start 单条命令超时 (ms) — 配置透传 */
        private final long execStartTimeoutMs;

        /** 测试用: 可注入 windowMs/pollMs 缩短 start 轮询窗口, 避免单测/IT 烧满 20s */
        ProcessRestartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                           ProcessHealthChecker healthChecker, long windowMs, long pollMs) {
            this(identity, process, patternMatcher, healthChecker, false, false,
                    new StopTuning(0, 0, 5_000L, 1, 45_000L, 0, 50L),
                    windowMs, pollMs, ProcessStartSupport.EXEC_START_TIMEOUT_MS);
        }

        /** 全参构造 (生产路径) — 调参全部来自 stone-plus.process.* 配置 */
        ProcessRestartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                           ProcessHealthChecker healthChecker, boolean debugStart, boolean force,
                           StopTuning stopTuning, long windowMs, long pollMs, long execStartTimeoutMs) {
            this.identity = identity;
            this.process = process;
            this.patternMatcher = patternMatcher;
            this.healthChecker = healthChecker;
            this.debugStart = debugStart;
            this.force = force;
            this.stopTuning = stopTuning;
            this.windowMs = windowMs;
            this.pollMs = pollMs;
            this.execStartTimeoutMs = execStartTimeoutMs;
        }

        @Override
        public HostIdentity identity() {
            return identity;
        }

        @Override
        public String targetId() {
            return process.getId();
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // restart 起点业务态: ACTIVE / READY / STOPPED / FAILED 都允许 (SPEC §4.3:
            // READY 状态也有"重启"按钮; §5.1: READY + start 等同"重启").
            // ACTIVE: stop 后跑 start (主流场景)
            // READY: main_pid 可能非空 (上次绑过) → 存活则先 stop, 再 start
            // STOPPED / FAILED: 跳过 stop, 直接跑 start (无 PID 可停)
            ProcessBusinessState entryState = process.getBusinessState();
            if (entryState != ProcessBusinessState.ACTIVE
                    && entryState != ProcessBusinessState.READY
                    && entryState != ProcessBusinessState.STOPPED
                    && entryState != ProcessBusinessState.FAILED) {
                return TaskResult.fail(identity,
                        "当前状态为 " + entryState + "，不允许重启。",
                        FailureCategory.UNKNOWN, process.getId());
            }

            // ===== 1. stop 阶段 (仅 ACTIVE/READY 且 main_pid 非空才跑; STOPPED/FAILED 跳过) =====
            Integer pid = process.getMainPid();
            if (pid != null && (entryState == ProcessBusinessState.ACTIVE
                    || entryState == ProcessBusinessState.READY)) {
                StopOutcome so = ProcessStopSupport.run(connection, process, healthChecker,
                        force, stopTuning);
                log.info("[processRestart] {} stop 阶段结局: {} ({})",
                        process.getId(), so.status(), so.code());
                // stop 结局独立回显 (v4): 未确认停止 → 中止 start, 按结局面落库
                switch (so.status()) {
                    case STOPPED, ALREADY_DEAD -> { /* 已确认死亡 (或本就没活), 进 start */ }
                    case ALIVE -> {
                        // 没杀干净 → stop 失败语义 (与 processStop 一致: FAILED + 保留 main_pid)
                        // 文案对齐落库语义: 业务态是 FAILED (非运行态), 但进程在主机上确实
                        // 还活着且 PID 未动 — 说清这两点, 给出下一步动作 (再次停止/强制停止)
                        return TaskResult.success(identity, stopAbortData(so,
                                "重启中止：旧进程 (PID=" + pid + ") 停止未生效，进程仍在运行；"
                                        + "已保留 PID，可再次尝试停止（必要时用强制停止）。"),
                                process.getId());
                    }
                    case REBIND, DRIFT_MULTI, UNVERIFIABLE -> {
                        // 被守护拉起 / 多候选 / 验证未完成 → 保持 ACTIVE ± 换绑 (与 processStop 一致)
                        return TaskResult.success(identity, stopAbortData(so,
                                "重启中止。" + so.message()), process.getId());
                    }
                }
            }

            // ===== 2. start 阶段 — 委托共享实现 (预匹配 + exec + 多轮轮询), 与 processStart 行为一致 =====
            return ProcessStartSupport.run(identity, connection, process, patternMatcher,
                    windowMs, pollMs, execStartTimeoutMs, debugStart);
        }

        /** stop 阶段中止数据 (code + pid + matchCount + 可选新 PID/身份 + message) */
        private Map<String, Object> stopAbortData(StopOutcome so, String message) {
            Map<String, Object> data = new HashMap<>();
            data.put("code", so.code().name());
            data.put("pid", so.pid());
            data.put("matchCount", so.matchCount());
            if (so.newPid() != null) data.put("newPid", so.newPid());
            if (so.winner() != null) data.put("winner", so.winner());
            if (so.meta() != null) data.put("meta", so.meta());
            data.put("message", message);
            return data;
        }
    }
}
