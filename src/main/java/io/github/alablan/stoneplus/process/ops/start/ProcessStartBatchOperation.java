package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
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

import java.util.List;
import java.util.Set;

/**
 * 进程纳管批量启动 op (processStartBatch, 2026-10-27).
 * <p>
 * <b>模式 A: 一个 task 装 N 个 item</b> (对齐探活批量化先例) — Resolver 批量解析
 * 产出 N 个 ResolvedTarget, Pipeline 逐 target 调 {@link #createTask(ResolvedTarget, ...)}
 * 产生 N 个单台任务 (各自一条 SSH 连接), 每 item 落一行 process_op_item.
 * <p>
 * 逐 item 流程:
 * <ol>
 *     <li><b>执行时新鲜重校验</b> (createTask 装载 + doExecute 判定 — 提交后状态
 *     可能漂移): 纳管已删 / 状态已不在候选 (DRAFT/STOPPED/FAILED/UNTRACKED) /
     *     无特征草稿 → SKIPPED item 带原因, <strong>不落业务态</strong> (防漂移误杀)</li>
 *     <li>委托 {@link ProcessStartSupport#run} (预匹配 + exec_start + 多轮轮询),
 *     与单条 processStart 行为完全一致</li>
 * </ol>
 * <p>
 * 不直接委托单条 {@link ProcessStartOperation}: 其内层 Task 的状态门产出
 * fail 结果, 单条 ResultHandler onFailure 会把状态漂移的纳管打成 FAILED
 * (批量语义要求 SKIPPED 不落库) — 门与落库语义不同, 必须分开.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStartBatchOperation implements SshOperation<ProcessStartBatchConfig, OperationSummary> {

    /** 批量启动候选态 (单一真相源: ProcessBatchSupport 冻结矩阵) */
    static final Set<ProcessBusinessState> CANDIDATES = ProcessBatchSupport.START_CANDIDATES;

    private final ProcessManagedMapper processMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessStartBatchTargetResolver targetResolver;
    private final ProcessStartBatchResultHandler resultHandler;
    private final ProcessOpItemWriter processOpItemWriter;
    private final StonePlusProperties properties;

    @Override
    public String name() {
        return "processStartBatch";
    }

    @Override
    public String description() {
        return "进程纳管 — 批量启动 (一个 task 装 N 个 item; 预匹配 + exec + 多轮轮询)";
    }

    @Override
    public Class<ProcessStartBatchConfig> configType() {
        return ProcessStartBatchConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessStartBatchTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessStartBatchConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessStartBatchConfig> itemWriter() {
        // 与单条 process op 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessStartBatchConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessStartBatchConfig config) {
        // 批量 op 只走 ResolvedTarget 路径 (Pipeline 批量签名); 单值调用 fail-fast
        throw new IllegalStateException(
                "processStartBatch 仅支持批量路径 (ResolvedTarget), 不支持单值 identity 调用");
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessStartBatchConfig config) {
        // 执行时新鲜装载 (对齐探活批量: createTask 在 worker 线程执行前一刻调,
        // 此处查到的即"执行时状态"; 提交侧已校验存在性, 已删 → SKIPPED 不抛)
        ProcessManaged process = processMapper.selectById(target.targetId());
        var pc = properties.getProcess();
        return new ProcessStartBatchTask(target.identity(), target.targetId(), process,
                patternMatcher, config.isDebug(),
                pc.getMatchWindow().toMillis(), pc.getMatchPollInterval().toMillis(),
                pc.getExecStartTimeout().toMillis());
    }

    /**
     * 批量启动单台任务 — 新鲜重校验 + 委托 {@link ProcessStartSupport}.
     */
    static class ProcessStartBatchTask extends AbstractSshTask {

        private final HostIdentity identity;
        /** 业务标识 = process_managed.id (提交后已删时 process 为 null 但 id 仍在) */
        private final String processId;
        /** createTask 时装载的纳管 (可能为 null — 提交后已被删除) */
        private final ProcessManaged process;
        private final ProcessPatternMatcher patternMatcher;
        private final boolean debugStart;
        private final long windowMs;
        private final long pollMs;
        private final long execStartTimeoutMs;

        ProcessStartBatchTask(HostIdentity identity, String processId, ProcessManaged process,
                              ProcessPatternMatcher patternMatcher, boolean debugStart,
                              long windowMs, long pollMs, long execStartTimeoutMs) {
            this.identity = identity;
            this.processId = processId;
            this.process = process;
            this.patternMatcher = patternMatcher;
            this.debugStart = debugStart;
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
            // 1. 新鲜重校验 (状态可能漂移 / 提交后删除): 不合格 → SKIPPED 不落业务态
            if (process == null) {
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("记录已删除，已跳过。"), processId);
            }
            String reason = ProcessBatchSupport.gateReason(process, CANDIDATES, "启动", true);
            if (reason != null) {
                log.info("[processStartBatch] {} SKIPPED: {}", processId, reason);
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("提交后状态已变化 — " + reason),
                        processId);
            }

            // 2. 委托共享 start 阶段 (预匹配 + exec + 多轮轮询), 与 processStart 行为一致;
            //    终局失败 (START_NO_MATCH_TIMEOUT) 转 fail — data 原样保留,
            //    ResultHandler.onFailure 按 code 落库 (task 级 failedCount 如实计数)
            return ProcessBatchSupport.toBusinessFailureIfDefinitive(
                    ProcessStartSupport.run(identity, connection, process, patternMatcher,
                            windowMs, pollMs, execStartTimeoutMs, debugStart),
                    identity, processId);
        }
    }
}
