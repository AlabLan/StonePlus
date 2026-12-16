package io.github.alablan.stoneplus.process.ops.detailcollect;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation.CollectStatus;
import io.github.alablan.stoneplus.process.service.IProcessExtraInfoService;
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
 * 进程扩展信息采集 op 结果处理器 — 镜像
 * {@link io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckResultHandler}
 * 的并行分发骨架, 落库面只剩 process_extra_info:
 * <ul>
 *     <li>{@code OK} — {@code extraInfoService.applyCollected} (差分派生 + upsert)</li>
 *     <li>{@code SKIPPED} — 非 ACTIVE / 未绑 PID / 全部 /proc 无输出, 不落库
 *     (不覆盖存量快照)</li>
 *     <li>onFailure — 仅日志, 采集失败不改变任何业务态 (与探活失败不误杀同哲学)</li>
 * </ul>
 * <p>
 * <b>并行写库</b>: Pipeline 攒齐单 task 全部 outcome 后一次性回调 {@link #dispatch},
 * resultDispatchExecutor 并行落库并 join (每纳管独立一行, 无乐观锁竞争).
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ProcessDetailCollectResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessDetailCollectConfig> {

    private final IProcessExtraInfoService extraInfoService;
    /** 并行写库池 — 手写构造器 + @Qualifier (多 Executor bean, Lombok 不复制 @Qualifier 到参数) */
    private final ThreadPoolTaskExecutor resultDispatchExecutor;

    public ProcessDetailCollectResultHandler(IProcessExtraInfoService extraInfoService,
                                             @Qualifier("resultDispatchExecutor")
                                             ThreadPoolTaskExecutor resultDispatchExecutor) {
        this.extraInfoService = extraInfoService;
        this.resultDispatchExecutor = resultDispatchExecutor;
    }

    /** 统一取 processId: 批量优先 outcome.targetId, 兜底 config 单值. */
    private static String processIdOf(TaskResult result, ProcessDetailCollectConfig config) {
        String tid = result.targetId();
        return tid != null ? tid : config.getProcessId();
    }

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessDetailCollectConfig config) {
        try {
            dispatchOne(outcome.result(), config);
        } catch (Exception e) {
            log.error("[processDetailCollect ResultHandler] onSuccess 失败: taskId={} processId={}",
                    outcome.result().targetId(), processIdOf(outcome.result(), config), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessDetailCollectConfig config) {
        // 采集异常不改变任何业务态 — 仅日志 (展示级数据, 失败 = UI"未知")
        TaskResult r = outcome.result();
        log.warn("[processDetailCollect] 采集执行失败, 不落库: processId={} reason={}",
                processIdOf(r, config), r.failureReason());
    }

    /**
     * 并行写库 (Pipeline 攒批后一次性调用, 见 SshOperation.parallelResultDispatch) —
     * 与探活 ResultHandler 同款 allOf().join 骨架: ItemWriter 随后读业务态做 compact
     * 判定, 未写完会读到旧状态.
     */
    @Override
    public void dispatch(List<TaskOutcome> outcomes, ProcessDetailCollectConfig config) {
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
                    log.warn("[processDetailCollect] 并行写库存在未完成项: {}", ex.toString());
                    return null;
                })
                .join();
    }

    private void dispatchOne(TaskResult result, ProcessDetailCollectConfig config) {
        Map<String, Object> data = result.data();
        String status = data.get("status") instanceof String
                ? (String) data.get("status") : CollectStatus.SKIPPED.name();
        String processId = processIdOf(result, config);

        if (!CollectStatus.OK.name().equals(status)) {
            log.debug("[processDetailCollect] SKIPPED 不落库: processId={} msg={}",
                    processId, data.get("message"));
            return;
        }
        if (!(data.get("snapshot") instanceof ProcessDetailSnapshot snapshot)) {
            log.warn("[processDetailCollect] 快照缺失, 不落库: processId={}", processId);
            return;
        }
        extraInfoService.applyCollected(processId, snapshot);
    }
}
