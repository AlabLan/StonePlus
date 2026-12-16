package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopOutcome;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopTuning;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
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
 * 进程纳管批量停止 op (processStopBatch, 2026-10-27).
 * <p>
 * <b>模式 A: 一个 task 装 N 个 item</b> — Resolver 批量解析产出 N 个
 * ResolvedTarget, 每 item 一条独立 SSH 连接, 一行 process_op_item.
 * force / observeSeconds 为批量级统一值.
 * <p>
 * 逐 item: 执行时新鲜重校验 (已删 / 非 ACTIVE → SKIPPED 不落业务态) →
 * 委托 {@link ProcessStopSupport#run} (探测 → 信号/脚本 → JVM 等死/升级 →
 * 死后观察, 与单条 processStop 同一实现) → 结局映射 (复制单条 Task 的
 * mapOutcome, 保持 data 键一致: code/pid/matchCount/newPid/winner/meta/message).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStopBatchOperation implements SshOperation<ProcessStopBatchConfig, OperationSummary> {

    /** 批量停止候选态 (单一真相源: ProcessBatchSupport 冻结矩阵) */
    static final Set<ProcessBusinessState> CANDIDATES = ProcessBatchSupport.STOP_CANDIDATES;

    private final ProcessManagedMapper processMapper;
    private final ProcessHealthChecker healthChecker;
    private final ProcessStopBatchTargetResolver targetResolver;
    private final ProcessStopBatchResultHandler resultHandler;
    private final ProcessOpItemWriter processOpItemWriter;
    private final StonePlusProperties properties;

    @Override
    public String name() {
        return "processStopBatch";
    }

    @Override
    public String description() {
        return "进程纳管 — 批量停止 (一个 task 装 N 个 item; 优雅/强制信号 + 死后探活判定)";
    }

    @Override
    public Class<ProcessStopBatchConfig> configType() {
        return ProcessStopBatchConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessStopBatchTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessStopBatchConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessStopBatchConfig> itemWriter() {
        return (TaskItemWriter<ProcessStopBatchConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessStopBatchConfig config) {
        // 批量 op 只走 ResolvedTarget 路径 (Pipeline 批量签名); 单值调用 fail-fast
        throw new IllegalStateException(
                "processStopBatch 仅支持批量路径 (ResolvedTarget), 不支持单值 identity 调用");
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessStopBatchConfig config) {
        ProcessManaged process = processMapper.selectById(target.targetId());
        // 观察窗换算与单条 ProcessStopOperation 一致: null=配置缺省 / 0=单轮裁决 / 自定义
        var pc = properties.getProcess();
        Integer reviveWatchSeconds = config.getReviveWatchSeconds();
        long reviveWatchMs = (reviveWatchSeconds == null
                ? pc.getStopReviveWatchSeconds() : reviveWatchSeconds) * 1000L;
        int graceSec = pc.getStopGraceSec();
        StopTuning tuning = new StopTuning(
                reviveWatchMs,
                pc.getMatchPollInterval().toMillis(),
                pc.getProbeTimeout().toMillis(),
                graceSec,
                graceSec * 1000L + 15_000L,
                pc.getKillWaitSec(),
                pc.getWaitPollMs().toMillis());
        return new ProcessStopBatchTask(target.identity(), target.targetId(), process,
                Boolean.TRUE.equals(config.getForce()), healthChecker, tuning);
    }

    /**
     * 批量停止单台任务 — 新鲜重校验 + 委托 {@link ProcessStopSupport}.
     */
    static class ProcessStopBatchTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final String processId;
        private final ProcessManaged process;
        private final boolean force;
        private final ProcessHealthChecker healthChecker;
        private final StopTuning tuning;

        ProcessStopBatchTask(HostIdentity identity, String processId, ProcessManaged process,
                             boolean force, ProcessHealthChecker healthChecker, StopTuning tuning) {
            this.identity = identity;
            this.processId = processId;
            this.process = process;
            this.force = force;
            this.healthChecker = healthChecker;
            this.tuning = tuning;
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
            // 1. 新鲜重校验: 已删 / 非 ACTIVE → SKIPPED 不落业务态
            if (process == null) {
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("记录已删除，已跳过。"), processId);
            }
            String reason = ProcessBatchSupport.gateReason(process, CANDIDATES, "停止", false);
            if (reason != null) {
                log.info("[processStopBatch] {} SKIPPED: {}", processId, reason);
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("提交后状态已变化 — " + reason),
                        processId);
            }

            // 2. 委托共享停止阶段 (与单条 processStop 同一实现)
            StopOutcome so = ProcessStopSupport.run(connection, process, healthChecker, force, tuning);
            log.info("[processStopBatch] {} 结局: {} ({})", processId, so.status(), so.code());
            return mapOutcome(so);
        }

        /** StopOutcome → TaskResult (data 键与单条保持一致: code/pid/matchCount/newPid/winner/meta/message) */
        private TaskResult mapOutcome(StopOutcome so) {
            return switch (so.status()) {
                case ALREADY_DEAD, STOPPED -> successResult(so.code(), so.message(), so.pid());
                case ALIVE -> TaskResult.fail(identity, so.message(),
                        FailureCategory.COMMAND_FAILED, processId);
                case REBIND, DRIFT_MULTI, UNVERIFIABLE -> verifyFailedResult(so);
            };
        }

        private TaskResult successResult(io.github.alablan.stoneplus.process.entity.LastChangeCode code,
                                         String msg, Integer pid) {
            Map<String, Object> data = new HashMap<>();
            data.put("code", code.name());
            if (pid != null) data.put("pid", pid);
            if (msg != null) data.put("message", msg);
            return TaskResult.success(identity, data, processId);
        }

        /** STOP_VERIFY_FAILED 结果 — 保持 ACTIVE + 告警; 候选唯一时带出新 PID (换绑重建身份) */
        private TaskResult verifyFailedResult(StopOutcome so) {
            Map<String, Object> data = new HashMap<>();
            data.put("code", io.github.alablan.stoneplus.process.entity.LastChangeCode.STOP_VERIFY_FAILED.name());
            data.put("pid", so.pid());
            data.put("matchCount", so.matchCount());
            if (so.newPid() != null) data.put("newPid", so.newPid());
            if (so.winner() != null) data.put("winner", so.winner());
            if (so.meta() != null) data.put("meta", so.meta());
            data.put("message", so.message());
            log.warn("[processStopBatch] 停止后验证失败: processId={} {}", processId, so.message());
            return TaskResult.success(identity, data, processId);
        }
    }
}
