package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 进程纳管探活 op 结果处理器.
 * <p>
 * 按 {@link TaskOutcome} data.status 落库 (对齐 start ResultHandler 的 dispatch 模式):
 * <ul>
 *     <li>{@code SKIPPED} — 非 ACTIVE / 未绑 PID, 不落库 (探活无意义)</li>
 *     <li>{@code ALIVE} — {@code applyHealthCheckAlive} (保持 ACTIVE + 补写缺失身份字段)</li>
 *     <li>{@code REBIND} — {@code applyHealthCheckRebind} (ACTIVE + 新 PID + BIND_REBIND_DRIFT +
 *     last_restart_count++ + last_restart_at)</li>
 *     <li>{@code FAILED} — {@code applyHealthCheckFailed} (FAILED + PROCESS_DIED, 清 mainPid)</li>
 *     <li>{@code DRIFT_MULTI} — {@code applyHealthCheckFailed} (DRAFT + PROCESS_DRIFT_MULTI, 清 mainPid)</li>
 * </ul>
 * 探活异常 (onFailure) 不落库 — 探活失败不改变业务态, 避免误杀 (SSH 抖动不应把 ACTIVE 打成 FAILED).
 *
 * <p>
 * <b>并行写库 (2026-11-19)</b>: override {@link #dispatch} — Pipeline 攒齐单 task 全部
 * outcome 后一次性回调, 本 handler 用 resultDispatchExecutor 并行落库并 join 等待完成.
 * 定时探活 947 纳管从逐条 ~23s 压到数秒 (每纳管独立事务写不同行). 单条失败隔离, 顺序无关.
 *
 * <p>
 * <b>批量探活兼容</b> (2026-09-08): processId 优先从 {@code outcome.result().targetId()} 取
 * (批量 Resolver 注入), 兜底 {@code config.getProcessId()} (旧单值路径).
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ProcessHealthCheckResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessHealthCheckConfig> {

    private final IProcessManagedService processService;
    /** 并行写库池 — 手写构造器 + @Qualifier (多 Executor bean, Lombok 不复制 @Qualifier 到参数) */
    private final ThreadPoolTaskExecutor resultDispatchExecutor;

    public ProcessHealthCheckResultHandler(IProcessManagedService processService,
                                           @Qualifier("resultDispatchExecutor") ThreadPoolTaskExecutor resultDispatchExecutor) {
        this.processService = processService;
        this.resultDispatchExecutor = resultDispatchExecutor;
    }

    /** 统一取 processId: 批量优先 outcome.targetId, 兜底 config 单值. */
    private static String processIdOf(TaskResult result, ProcessHealthCheckConfig config) {
        String tid = result.targetId();
        return tid != null ? tid : config.getProcessId();
    }

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessHealthCheckConfig config) {
        try {
            dispatch(outcome.result(), config);
        } catch (Exception e) {
            log.error("[processHealthCheck ResultHandler] onSuccess 失败: taskId={} processId={}",
                    outcome.result().targetId(), processIdOf(outcome.result(), config), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessHealthCheckConfig config) {
        // 探活异常不改变业务态 — 仅日志 (避免 SSH 抖动误杀 ACTIVE)
        TaskResult r = outcome.result();
        log.warn("[processHealthCheck] 探活执行失败, 不落库: processId={} reason={}",
                processIdOf(r, config), r.failureReason());
    }

    /**
     * 并行写库 (Pipeline 攒批后一次性调用, 见 SshOperation.parallelResultDispatch).
     * <p>
     * 每条 outcome 提交到 resultDispatchExecutor 并行执行 onSuccess/onFailure — 探活的
     * onSuccess 内部已有 try-catch (坏 handler 不拖垮其他), 每行独立事务、不同 processId
     * 无乐观锁竞争. 用 {@code allOf().join()} 等全部完成才返回: Pipeline 随后立即让
     * ItemWriter 读业务态做 compact 判定 (ProcessOpItemWriter:48), 未写完会读到旧状态.
     * <p>
     * 每 outcome 独立 Runnable 且 onSuccess/onFailure 无共享可变状态 (只有 final service
     * 依赖 + 静态工具方法), 线程安全.
     */
    @Override
    public void dispatch(List<TaskOutcome> outcomes, ProcessHealthCheckConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;
        List<CompletableFuture<Void>> futures = new ArrayList<>(outcomes.size());
        for (TaskOutcome outcome : outcomes) {
            futures.add(CompletableFuture.runAsync(() -> {
                if (outcome.result().success()) {
                    onSuccess(outcome, config);
                } else {
                    onFailure(outcome, config);
                }
            }, resultDispatchExecutor));
        }
        // 兜底: onSuccess/onFailure 已各自 catch, 这里再包一层确保单条意外异常不影响 join
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .exceptionally(ex -> {
                    log.warn("[processHealthCheck] 并行写库存在未完成项: {}", ex.toString());
                    return null;
                })
                .join();
    }

    private void dispatch(TaskResult result, ProcessHealthCheckConfig config) {
        Map<String, Object> data = result.data();
        String status = data.get("status") instanceof String
                ? (String) data.get("status") : "SKIPPED";
        String message = data.get("message") instanceof String
                ? (String) data.get("message") : "探活";
        String processId = processIdOf(result, config);

        ProcessHealthChecker.HealthStatus st;
        try {
            st = ProcessHealthChecker.HealthStatus.valueOf(status);
        } catch (Exception e) {
            log.warn("[processHealthCheck] 未知探活状态, 按 SKIPPED 处理: status={}", status);
            return;
        }

        switch (st) {
            case ALIVE -> {
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                processService.applyHealthCheckAlive(processId, meta, message);
            }
            case REBIND -> {
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                processService.applyHealthCheckRebind(processId, winner, meta, message);
            }
            case FAILED -> processService.applyHealthCheckFailed(processId,
                    data.containsKey("matchCount") ? (Integer) data.get("matchCount") : 0,
                    LastChangeCode.PROCESS_DIED, message);
            case DRIFT_MULTI -> processService.applyHealthCheckFailed(processId,
                    data.containsKey("matchCount") ? (Integer) data.get("matchCount") : 0,
                    LastChangeCode.PROCESS_DRIFT_MULTI, message);
            default -> log.debug("[processHealthCheck] SKIPPED 不落库: processId={} msg={}",
                    processId, message);
        }
    }
}
