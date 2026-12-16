package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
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
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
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
import java.util.Set;

/**
 * 进程纳管批量重启 op (processRestartBatch, 2026-10-27).
 * <p>
 * <b>模式 A: 一个 task 装 N 个 item</b> — 每 item 一条独立 SSH 连接,
 * stop + start 组合 (对齐单条 {@code ProcessRestartOperation} 的组合方式,
 * restart 没有 Support 类: stop 阶段委托 {@link ProcessStopSupport},
 * start 阶段委托 {@link ProcessStartSupport}).
 * <p>
 * 逐 item: 执行时新鲜重校验 (已删 / 非 ACTIVE/READY/STOPPED/FAILED →
 * SKIPPED 不落业务态) → stop 阶段 (仅 ACTIVE/READY 且 main_pid 非空;
 * 观察窗 restart-observe-seconds=0 单轮裁决) 结局独立回显 (未确认停止
 * 中止 start, 不再靠预匹配倒推) → start 阶段 (预匹配 + exec + 多轮轮询).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessRestartBatchOperation implements SshOperation<ProcessRestartBatchConfig, OperationSummary> {

    /** 批量重启候选态 (单一真相源: ProcessBatchSupport 冻结矩阵) */
    static final Set<ProcessBusinessState> CANDIDATES = ProcessBatchSupport.RESTART_CANDIDATES;

    private final ProcessManagedMapper processMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessHealthChecker healthChecker;
    private final ProcessRestartBatchTargetResolver targetResolver;
    private final ProcessRestartBatchResultHandler resultHandler;
    private final ProcessOpItemWriter processOpItemWriter;
    private final StonePlusProperties properties;

    @Override
    public String name() {
        return "processRestartBatch";
    }

    @Override
    public String description() {
        return "进程纳管 — 批量重启 (一个 task 装 N 个 item; stop 阶段单轮死确认 + start 阶段)";
    }

    @Override
    public Class<ProcessRestartBatchConfig> configType() {
        return ProcessRestartBatchConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessRestartBatchTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessRestartBatchConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessRestartBatchConfig> itemWriter() {
        return (TaskItemWriter<ProcessRestartBatchConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessRestartBatchConfig config) {
        // 批量 op 只走 ResolvedTarget 路径 (Pipeline 批量签名); 单值调用 fail-fast
        throw new IllegalStateException(
                "processRestartBatch 仅支持批量路径 (ResolvedTarget), 不支持单值 identity 调用");
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessRestartBatchConfig config) {
        ProcessManaged process = processMapper.selectById(target.targetId());
        // stop 阶段调参与单条 ProcessRestartOperation 一致 (restart-revive-watch-seconds=0 单轮裁决)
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
        return new ProcessRestartBatchTask(target.identity(), target.targetId(), process,
                patternMatcher, healthChecker, config.isDebug(), config.isForce(), stopTuning,
                pc.getMatchWindow().toMillis(), pc.getMatchPollInterval().toMillis(),
                pc.getExecStartTimeout().toMillis());
    }

    /**
     * 批量重启单台任务 — 新鲜重校验 + stop/start 组合.
     */
    static class ProcessRestartBatchTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final String processId;
        private final ProcessManaged process;
        private final ProcessPatternMatcher patternMatcher;
        private final ProcessHealthChecker healthChecker;
        private final boolean debugStart;
        private final boolean force;
        private final StopTuning stopTuning;
        private final long windowMs;
        private final long pollMs;
        private final long execStartTimeoutMs;

        ProcessRestartBatchTask(HostIdentity identity, String processId, ProcessManaged process,
                                 ProcessPatternMatcher patternMatcher, ProcessHealthChecker healthChecker,
                                 boolean debugStart, boolean force, StopTuning stopTuning,
                                 long windowMs, long pollMs, long execStartTimeoutMs) {
            this.identity = identity;
            this.processId = processId;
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
            return processId;
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // 1. 新鲜重校验: 已删 / 状态不在候选 → SKIPPED 不落业务态
            if (process == null) {
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("记录已删除，已跳过。"), processId);
            }
            String reason = ProcessBatchSupport.gateReason(process, CANDIDATES, "重启", false);
            if (reason != null) {
                log.info("[processRestartBatch] {} SKIPPED: {}", processId, reason);
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("提交后状态已变化 — " + reason),
                        processId);
            }

            // ===== 2. stop 阶段 (仅 ACTIVE/READY 且 main_pid 非空; STOPPED/FAILED 跳过) =====
            Integer pid = process.getMainPid();
            if (pid != null && (process.getBusinessState() == ProcessBusinessState.ACTIVE
                    || process.getBusinessState() == ProcessBusinessState.READY)) {
                StopOutcome so = ProcessStopSupport.run(connection, process, healthChecker,
                        force, stopTuning);
                log.info("[processRestartBatch] {} stop 阶段结局: {} ({})",
                        processId, so.status(), so.code());
                // stop 结局独立回显 (对齐单条 restart v4 双 outcome): 未确认停止 → 中止 start
                switch (so.status()) {
                    case STOPPED, ALREADY_DEAD -> { /* 已确认死亡, 进 start */ }
                    case ALIVE -> {
                        // 没杀干净 → stop 失败语义 (FAILED + 保留 main_pid), 中止 start;
                        // 终局失败转 fail (data 原样保留, handler.onFailure 按 code 落库 —
                        // task 级 failedCount 如实计数);
                        // failureReason 只放事实描述, 指导文案留在 data.message (review P5)
                        String message = "重启中止：旧进程 (PID=" + pid + ") 停止未生效，进程仍在运行；"
                                + "已保留 PID，可再次尝试停止（必要时用强制停止）。";
                        return new TaskResult(identity, false,
                                "重启中止：旧进程 (PID=" + pid + ") 停止未生效，进程仍在运行",
                                stopAbortData(so, message),
                                java.util.Optional.of(FailureCategory.COMMAND_FAILED), processId);
                    }
                    case REBIND, DRIFT_MULTI, UNVERIFIABLE -> {
                        // 被守护拉起 / 多候选 / 验证未完成 → 保持 ACTIVE ± 换绑, 中止 start
                        // (非失败结局 — 业务态保持运行中, 走 success + 前端"待确认"展示)
                        return TaskResult.success(identity, stopAbortData(so,
                                "重启中止。" + so.message()), processId);
                    }
                }
            }

            // ===== 3. start 阶段 — 与 processStart 行为一致; 终局失败转 fail =====
            return ProcessBatchSupport.toBusinessFailureIfDefinitive(
                    ProcessStartSupport.run(identity, connection, process, patternMatcher,
                            windowMs, pollMs, execStartTimeoutMs, debugStart),
                    identity, processId);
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
