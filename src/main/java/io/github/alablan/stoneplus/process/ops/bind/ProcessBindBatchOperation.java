package io.github.alablan.stoneplus.process.ops.bind;

import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 进程纳管批量绑定 op (processBindBatch, 2026-10-27) — <strong>批量四件套里
 * 唯一的新业务逻辑</strong> (start/stop/restart 都是既有逻辑的批量壳).
 * <p>
 * bind 没有对应的单条异步 op (现有 confirm-bind 是同步 SSH 端点, 自建连接) —
 * 本 op 用 Pipeline 传入的连接对每个纳管跑特征匹配, 三分裁决:
 * <ul>
 *     <li>候选=1 → <b>BIND_OK</b> (success): 读 /proc meta + 落库 (applyBatchBindOk:
     *     先清后填重建身份 + main_pid + ACTIVE, 复用 confirm-bind 语义)</li>
 *     <li>候选=N → <b>BIND_AMBIGUOUS</b> (fail, data 保留): 附候选数,
 *     不落业务态只回填 last_match_count (applyBatchBindMiss)</li>
 *     <li>候选=0 → <b>BIND_NO_MATCH</b> (fail, data 保留): 同上只回填
 *     last_match_count</li>
 * </ul>
 * 未达成两态转 fail 是 2026-10-27 用户确认的语义 (对齐批量启动终局失败):
 * item.success=false + task failedCount/PARTIAL 如实计数 — "未达成"是
 * 明确结论而非执行故障, item"状态"列由前端按 data.status 显示
 * 「绑定歧义/未命中」, 分类措辞从严、结论措辞准确.
 * 候选态: DRAFT / READY / UNTRACKED (FAILED 排除 — 批量自动强绑可能掩盖真实故障,
 * 留给单条"强绑恢复"; ACTIVE 已绑定无意义).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessBindBatchOperation implements SshOperation<ProcessBindBatchConfig, OperationSummary> {

    /** 批量绑定候选态 (单一真相源: ProcessBatchSupport 冻结矩阵) */
    static final Set<ProcessBusinessState> CANDIDATES = ProcessBatchSupport.BIND_CANDIDATES;

    /** result_data.status 三分结果键值 (任务详情页按此分组展示) */
    public static final String STATUS_BIND_OK = "BIND_OK";
    public static final String STATUS_BIND_AMBIGUOUS = "BIND_AMBIGUOUS";
    public static final String STATUS_BIND_NO_MATCH = "BIND_NO_MATCH";

    private final ProcessManagedMapper processMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessBindBatchTargetResolver targetResolver;
    private final ProcessBindBatchResultHandler resultHandler;
    private final ProcessOpItemWriter processOpItemWriter;

    @Override
    public String name() {
        return "processBindBatch";
    }

    @Override
    public String description() {
        return "进程纳管 — 批量自动绑定 (一个 task 装 N 个 item; 特征匹配三分裁决)";
    }

    @Override
    public Class<ProcessBindBatchConfig> configType() {
        return ProcessBindBatchConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessBindBatchTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessBindBatchConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessBindBatchConfig> itemWriter() {
        return (TaskItemWriter<ProcessBindBatchConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessBindBatchConfig config) {
        // 批量 op 只走 ResolvedTarget 路径 (Pipeline 批量签名); 单值调用 fail-fast
        throw new IllegalStateException(
                "processBindBatch 仅支持批量路径 (ResolvedTarget), 不支持单值 identity 调用");
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessBindBatchConfig config) {
        ProcessManaged process = processMapper.selectById(target.targetId());
        return new ProcessBindBatchTask(target.identity(), target.targetId(), process,
                patternMatcher);
    }

    /**
     * 批量绑定单台任务 — 新鲜重校验 + 特征匹配三分裁决.
     */
    static class ProcessBindBatchTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final String processId;
        private final ProcessManaged process;
        private final ProcessPatternMatcher patternMatcher;

        ProcessBindBatchTask(HostIdentity identity, String processId, ProcessManaged process,
                              ProcessPatternMatcher patternMatcher) {
            this.identity = identity;
            this.processId = processId;
            this.process = process;
            this.patternMatcher = patternMatcher;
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
            // 1. 新鲜重校验: 已删 / 状态不在候选 (DRAFT/READY/UNTRACKED) → SKIPPED
            if (process == null) {
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("记录已删除，已跳过。"), processId);
            }
            String reason = ProcessBatchSupport.gateReason(process, CANDIDATES, "绑定", true);
            if (reason != null) {
                log.info("[processBindBatch] {} SKIPPED: {}", processId, reason);
                return TaskResult.success(identity,
                        ProcessBatchSupport.skippedData("提交后状态已变化 — " + reason),
                        processId);
            }

            // 2. 特征匹配 (复用 Pipeline 连接; gate 已保证 includes 非空)
            ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(process);
            List<ProcessCandidate> candidates;
            try {
                candidates = patternMatcher.match(connection, spec);
            } catch (Exception e) {
                // 匹配异常 (SSH 抖动/命令失败): item 失败, 不落业务态 (绑定失败 ≠ 状态变更)
                log.warn("[processBindBatch] {} 特征匹配异常: {}", processId, e.getMessage());
                return TaskResult.fail(identity,
                        "特征匹配异常: " + e.getMessage(),
                        FailureCategory.COMMAND_FAILED, processId);
            }

            int count = candidates.size();
            if (count == 1) {
                ProcessCandidate winner = candidates.get(0);
                ProcessCandidate.Meta meta = readMetaQuietly(connection, winner.pid());
                Map<String, Object> data = new HashMap<>();
                data.put("status", STATUS_BIND_OK);
                data.put("pid", winner.pid());
                data.put("winner", winner);
                if (meta != null) data.put("meta", meta);
                data.put("message", "特征匹配命中唯一进程 (PID=" + winner.pid()
                        + ")，已自动绑定并进入运行状态。");
                return TaskResult.success(identity, data, processId);
            }
            // 未达成 (多候选 / 零候选) → fail (2026-10-27 用户确认): data 原样保留
            // (status/matchCount/message), handler.onFailure 按 status 走 applyBatchBindMiss
            // (落库语义不变: 只回填 last_match_count, 业务态不动) — task 级
            // failedCount/PARTIAL 如实计数; item"状态"列由前端按 status 显示
            // 「绑定歧义/未命中」而非红色"失败" (status 优先于 success 位)
            if (count > 1) {
                Map<String, Object> data = new HashMap<>();
                data.put("status", STATUS_BIND_AMBIGUOUS);
                data.put("matchCount", count);
                data.put("message", "特征匹配到 " + count + " 个进程，无法确定唯一接管目标，未绑定。"
                        + "请在「特征匹配」中调整特征使候选唯一后重试。");
                log.info("[processBindBatch] {} BIND_AMBIGUOUS: {}", processId, count);
                // failureReason 只放事实描述 (item.error_message 列语义是"失败原因",
                // 指导文案留在 data.message 由前端结果列带出 — 2026-10-27 review P5)
                return new TaskResult(identity, false,
                        "特征匹配到 " + count + " 个进程，未绑定", data,
                        java.util.Optional.of(FailureCategory.COMMAND_FAILED), processId);
            }
            Map<String, Object> data = new HashMap<>();
            data.put("status", STATUS_BIND_NO_MATCH);
            data.put("matchCount", 0);
            data.put("message", "未发现匹配进程，未绑定。请确认服务是否在运行或调整特征。");
            log.info("[processBindBatch] {} BIND_NO_MATCH", processId);
            return new TaskResult(identity, false,
                    "未发现匹配进程，未绑定", data,
                    java.util.Optional.of(FailureCategory.COMMAND_FAILED), processId);
        }

        /** 读 /proc meta (失败仅 warn 不阻塞 — 对齐 ProcessStartSupport.readMetaQuietly) */
        private ProcessCandidate.Meta readMetaQuietly(SshConnection connection, Integer pid) {
            try {
                return patternMatcher.readProcMeta(connection, pid);
            } catch (Exception e) {
                log.warn("[processBindBatch] 读 /proc 失败: processId={} pid={} error={}",
                        processId, pid, e.getMessage());
                return null;
            }
        }
    }
}
