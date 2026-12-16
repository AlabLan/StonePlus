package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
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

/**
 * 进程纳管探活 op.
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §10.2} — 定时探活 + 漂移检测:
 * <ol>
 *     <li>防御: 非 ACTIVE / mainPid 为空 → SKIPPED (ResultHandler 不落库)</li>
 *     <li>{@code kill -0 <pid>} 存活探测 (复用已有连接)</li>
 *     <li>存活 + 身份一致 → ALIVE (保持 ACTIVE, ResultHandler 顺带补写缺失身份字段)</li>
 *     <li>死 / 漂移 → 特征匹配:
 *         <ul>
 *             <li>候选=0 → FAILED ({@code PROCESS_DIED})</li>
 *             <li>候选=1 → REBIND ({@code BIND_REBIND_DRIFT}, 自动重绑保持 ACTIVE, restart_count++)</li>
 *             <li>候选=N → DRIFT_MULTI ({@code PROCESS_DRIFT_MULTI}, 转 DRAFT)</li>
 *         </ul>
 *     </li>
 * </ol>
 * 探活全程复用 Pipeline 传入的连接, 不新建连接.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessHealthCheckOperation implements SshOperation<ProcessHealthCheckConfig, OperationSummary> {

    private final ProcessManagedMapper processMapper;
    private final ProcessHealthChecker healthChecker;
    private final ProcessHealthCheckTargetResolver targetResolver;
    private final ProcessHealthCheckResultHandler resultHandler;
    private final io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter processOpItemWriter;

    @Override
    public String name() {
        return "processHealthCheck";
    }

    @Override
    public String description() {
        return "进程纳管 — 定时探活 (kill -0 + 身份比对 + 漂移自动重绑)";
    }

    @Override
    public Class<ProcessHealthCheckConfig> configType() {
        return ProcessHealthCheckConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessHealthCheckTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessHealthCheckConfig> resultHandler() {
        return resultHandler;
    }

    /**
     * 定时探活是"单 task 947 纳管 × 每目标一次独立事务"的写库画像 — 逐条串行 ~23s,
     * 开启并行分发后由 ResultHandler.dispatch 用 resultDispatchExecutor 并行写 + join.
     * 每纳管写不同行 (无乐观锁竞争), 探活异常/变更操作不会与同批其他 outcome 冲突.
     */
    @Override
    public boolean parallelResultDispatch() {
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessHealthCheckConfig> itemWriter() {
        // 与 start/stop/restart 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessHealthCheckConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessHealthCheckConfig config) {
        // 旧单值路径 (兼容存量 config_json + 单测构造)
        return createTaskForProcess(identity, config.getProcessId());
    }

    @Override
    public SshTask createTask(ResolvedTarget target, ProcessHealthCheckConfig config) {
        // 批量路径: processId 优先从 target.targetId() 取, 兜底 config.getProcessId()
        String processId = target.targetId() != null ? target.targetId() : config.getProcessId();
        return createTaskForProcess(target.identity(), processId);
    }

    private SshTask createTaskForProcess(HostIdentity identity, String processId) {
        if (processId == null) {
            throw new IllegalStateException("processHealthCheck processId 为空 (批量路径 targetId 缺失且 config 无单值)");
        }
        ProcessManaged process = processMapper.selectById(processId);
        if (process == null) {
            throw new IllegalStateException("process_managed 不存在: " + processId);
        }
        return new ProcessHealthCheckTask(identity, process, healthChecker);
    }

    /**
     * 探活单台任务.
     * <p>
     * 探活本身"执行成功" (SSH OK) 一律返回 {@link TaskResult#success} + data.status 判定;
     * 业务态变化 (FAILED / DRAFT / 重绑) 由 ResultHandler 按 status 落库 — 与 start op
     * "matchCount 判定不通过 success/fail 表达"同模式.
     */
    static class ProcessHealthCheckTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final ProcessManaged process;
        private final ProcessHealthChecker healthChecker;

        ProcessHealthCheckTask(HostIdentity identity, ProcessManaged process,
                               ProcessHealthChecker healthChecker) {
            this.identity = identity;
            this.process = process;
            this.healthChecker = healthChecker;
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
            try {
                ProcessHealthChecker.HealthCheckOutcome outcome = healthChecker.probe(connection, process);
                Map<String, Object> data = new HashMap<>();
                data.put("status", outcome.status().name());
                data.put("message", outcome.message());
                if (outcome.matchCount() >= 0) {
                    data.put("matchCount", outcome.matchCount());
                }
                if (outcome.winner() != null) {
                    data.put("winner", outcome.winner());
                }
                if (outcome.meta() != null) {
                    data.put("meta", outcome.meta());
                }
                return TaskResult.success(identity, data, process.getId());
            } catch (Exception e) {
                // 探活异常 (SSH 命令失败): 不改变业务态 (避免误杀), 记失败结果由 ResultHandler 忽略
                log.warn("[processHealthCheck] {} 探活异常: {}", process.getId(), e.getMessage());
                return TaskResult.fail(identity, "探活异常: " + e.getMessage(),
                        FailureCategory.UNKNOWN, process.getId());
            }
        }
    }
}
