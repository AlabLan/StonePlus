package io.github.alablan.stoneplus.process.ops.detailcollect;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
import io.github.alablan.stoneplus.process.service.internal.ProcessDetailCollector;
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

/**
 * 进程纳管扩展信息采集 op (展示专用).
 * <p>
 * 镜像 {@link io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckOperation}
 * 的骨架, 但语义刻意最薄: 只读 /proc 快照 + 落 process_extra_info, <strong>不改任何业务态、
 * 不触碰身份字段、不影响探活判定</strong> — 这是"展示级采集独立成 op"的全部意义
 * (探活是判定链, 出幺蛾子会误判漂移; 本 op 出幺蛾子最多 UI 显示"未知").
 * <p>
 * 执行流:
 * <ol>
 *     <li>防御: 非 ACTIVE / mainPid 为空 → success + {@code status=SKIPPED}
 *     (ResultHandler 不落库, 对齐探活 SKIPPED 语义)</li>
 *     <li>{@link ProcessDetailCollector#collect} — 单 PID 3 条 /proc 微读命令
 *     (probe-timeout 预算, 负载免疫)</li>
 *     <li>快照放 data["snapshot"], ResultHandler 差分 + upsert</li>
 * </ol>
 * 探活全程复用 Pipeline 传入的连接, 不新建连接.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessDetailCollectOperation implements SshOperation<ProcessDetailCollectConfig, OperationSummary> {

    private final ProcessManagedMapper processMapper;
    private final ProcessDetailCollector collector;
    private final ProcessDetailCollectTargetResolver targetResolver;
    private final ProcessDetailCollectResultHandler resultHandler;
    private final ProcessOpItemWriter processOpItemWriter;

    @Override
    public String name() {
        return "processDetailCollect";
    }

    @Override
    public String description() {
        return "进程纳管 — 扩展信息采集 (展示专用: /proc 直读进程画像 + 主机画像 + 环境变量脱敏)";
    }

    @Override
    public Class<ProcessDetailCollectConfig> configType() {
        return ProcessDetailCollectConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessDetailCollectTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessDetailCollectConfig> resultHandler() {
        return resultHandler;
    }

    /**
     * 单 task N item × 每目标独立一行 (process_extra_info) — 与定时探活同画像, 开并行分发
     * (每纳管写不同行, 无乐观锁竞争).
     */
    @Override
    public boolean parallelResultDispatch() {
        return true;
    }

    @Override
    public TaskItemWriter<ProcessDetailCollectConfig> itemWriter() {
        // 与 start/stop/restart/healthCheck 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessDetailCollectConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    /**
     * 单目标预算: JSch 连接 10s + 认证读 10s + 3 条 exec × probe-timeout(默认 5s) ≈ 35s + 余量.
     */
    @Override
    public long perItemBudgetMillis() {
        return 45_000;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessDetailCollectConfig config) {
        // 旧单值路径 (兼容存量 config_json + 单测构造)
        return createTaskForProcess(identity, config.getProcessId());
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessDetailCollectConfig config) {
        // 批量路径: processId 优先从 target.targetId() 取, 兜底 config.getProcessId()
        String processId = target.targetId() != null ? target.targetId() : config.getProcessId();
        return createTaskForProcess(target.identity(), processId);
    }

    private SshTask createTaskForProcess(HostIdentity identity, String processId) {
        if (processId == null) {
            throw new IllegalStateException("processDetailCollect processId 为空 (批量路径 targetId 缺失且 config 无单值)");
        }
        ProcessManaged process = processMapper.selectById(processId);
        if (process == null) {
            throw new IllegalStateException("process_managed 不存在: " + processId);
        }
        return new ProcessDetailCollectTask(identity, process, collector);
    }

    /** 采集状态 (data["status"] 的取值域, ResultHandler 按此裁决) */
    public enum CollectStatus {
        /** 采集成功, 快照在 data["snapshot"] */
        OK,
        /** 非 ACTIVE / 未绑 PID — 无采集意义, ResultHandler 不落库 (对齐探活 SKIPPED) */
        SKIPPED
    }

    /**
     * 扩展信息采集单台任务.
     * <p>
     * "执行成功" (SSH OK) 一律 {@link TaskResult#success} + {@code status} 裁决 —
     * 与探活 op "业务态变化由 ResultHandler 表达"同模式; 采集失败 (SSH 命令异常) 走
     * fail, ResultHandler 仅记日志不改任何业务态.
     */
    static class ProcessDetailCollectTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final ProcessManaged process;
        private final ProcessDetailCollector collector;

        ProcessDetailCollectTask(HostIdentity identity, ProcessManaged process,
                                 ProcessDetailCollector collector) {
            this.identity = identity;
            this.process = process;
            this.collector = collector;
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
            // ① 防御: 扩展信息只对"运行中且有 PID"的纳管有意义 (提交与执行间状态可能已变化)
            if (process.getBusinessState() != ProcessBusinessState.ACTIVE
                    || process.getMainPid() == null || process.getMainPid() <= 0) {
                Map<String, Object> skipped = new HashMap<>();
                skipped.put("status", CollectStatus.SKIPPED.name());
                skipped.put("message", "非 ACTIVE 或未绑定 PID, 跳过采集 (state="
                        + process.getBusinessState() + ", PID=" + process.getMainPid() + ")");
                return TaskResult.success(identity, skipped, process.getId());
            }

            try {
                // ② 采集 (单 PID 3 条 /proc 微读, fail-soft)
                ProcessDetailSnapshot raw = collector.collect(
                        connection, process.getMainPid(), process.getDeployPath());
                Map<String, Object> data = new HashMap<>();
                if (raw == null) {
                    // 全部 /proc 读取无输出 = 进程大概率已退出: 记 success + 空采集,
                    // ResultHandler 不落库 (不覆盖上一轮有效快照)
                    data.put("status", CollectStatus.SKIPPED.name());
                    data.put("message", "全部 /proc 读取均无输出 (进程已退出?), 不覆盖存量快照");
                    return TaskResult.success(identity, data, process.getId());
                }
                // ③ 快照进 data (ResultHandler 差分 + upsert)
                data.put("status", CollectStatus.OK.name());
                data.put("message", "扩展信息采集完成");
                data.put("snapshot", raw);
                return TaskResult.success(identity, data, process.getId());
            } catch (Exception e) {
                log.warn("[processDetailCollect] {} 采集异常: {}", process.getId(), e.getMessage());
                return TaskResult.fail(identity, "扩展信息采集异常: " + e.getMessage(),
                        FailureCategory.UNKNOWN, process.getId());
            }
        }
    }
}
