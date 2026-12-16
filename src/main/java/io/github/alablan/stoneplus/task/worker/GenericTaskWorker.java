package io.github.alablan.stoneplus.task.worker;

import io.github.alablan.stoneplus.common.constants.DemoConstants;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.ssh.core.SshTaskPipeline;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.service.TaskService;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 通用任务 Worker - 定时 poll + 执行 task.
 * <p>
 * 关键设计:
 * <ul>
 *     <li>poll 间隔由 {@code stone-plus.task.worker.poll-interval-ms} 控制.</li>
 *     <li>Worker poll 前检查 sshExecutor 队列深度, 超过配置阈值 (默认 50%) 则暂停
 *         (反压, 避免 sshExecutor 满后 CallerRunsPolicy 反压 Worker 线程).</li>
 *     <li>抢锁用 CAS 乐观条件 (PENDING → RUNNING), 多 Worker 实例并发安全.</li>
 *     <li>抢到 RUNNING 后立刻 re-read task, 若已 CANCELLED 直接 return.</li>
 *     <li>attributes 透传到 {@code OperationContext.attributes}.</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GenericTaskWorker {

    private final SshOperationRegistry registry;
    private final SshTaskPipeline pipeline;
    private final TaskService taskService;
    private final StonePlusProperties properties;

    /**
     * Spring 注入的 {@link ThreadPoolTaskExecutor} — {@code extends ExecutorConfigurationSupport},
     * <strong>不</strong> extends {@link ThreadPoolExecutor}. 看 queue 深度需走
     * {@link ThreadPoolTaskExecutor#getThreadPoolExecutor()} 拿底层 JDK 池.
     */
    @Qualifier("sshExecutor")
    private final ThreadPoolTaskExecutor sshExecutor;

    @Qualifier("taskWorkerExecutor")
    private final Executor taskWorkerExecutor;

    /**
     * {@link Scheduled} 入口: 受 {@code scheduler-enabled} 开关控制.
     * <p>
     * 关闭时 short-circuit 直接 return —— 这是跨 context 污染防御的关键:
     * Spring TestContext 缓存下, 同一 JVM 内可能有多个 ApplicationContext 共存,
     * 各自的 GenericTaskWorker 都注册到 TaskScheduler, 会互相抢 PENDING task.
     * 测试 profile 下默认关闭, 让反压/调度敏感测试用 {@link #poll()} 显式控制时序.
     * <p>
     * {@code @Scheduled} 包装与公开 {@link #poll()} 拆分, 保证手动 poll 不受 scheduler-enabled 影响.
     */
    @Scheduled(fixedDelayString = "${stone-plus.task.worker.poll-interval-ms:1000}")
    void scheduledPoll() {
        if (!properties.getTask().getWorker().isSchedulerEnabled()) {
            return;
        }
        poll();
    }

    /**
     * 公开 API: 实际拉取并执行 PENDING task. 不受 scheduler-enabled 影响,
     * 测试 / 业务代码可显式调用以精确控制 poll 时机.
     * <p>
     * 反压: sshExecutor 队列深度占比超过配置阈值 (默认 50%) 时本轮 poll 暂停,
     * 等 Worker 消化. 判定逻辑收在 {@link BackpressureDecider} 便于纯函数
     * 单元测试 (ms 级覆盖全部边界).
     * <p>
     * Spring 注入的是 ThreadPoolTaskExecutor (extends ExecutorConfigurationSupport, 不
     * extends ThreadPoolExecutor), 看 queue 深度须经 {@code getThreadPoolExecutor()} 拿底层
     * JDK ThreadPoolExecutor.
     */
    public void poll() {
        int batchSize = properties.getTask().getWorker().getPollBatchSize();
        double threshold = properties.getTask().getWorker().getSshQueueThreshold();

        // 反压: sshExecutor 队列深度超过配置阈值时暂停. 判定逻辑见 BackpressureDecider.
        ThreadPoolExecutor sshPool = sshExecutor.getThreadPoolExecutor();
        int queueSize = sshPool.getQueue().size();
        int queueCapacity = queueSize + sshPool.getQueue().remainingCapacity();
        // 心跳降 DEBUG: 1Hz 空转不算业务事件; 反压触发仍走 warn, 任务完成仍走 info.
        log.debug("[Worker-poll] queueSize={}/{} threshold={}", queueSize, queueCapacity, threshold);
        if (BackpressureDecider.isActive(queueSize, queueCapacity, threshold)) {
            // SLF4J {} 不解析 printf 格式说明符 ({:.0%} 会被原样输出), 预计算百分比.
            int thresholdPct = (int) Math.round(threshold * 100);
            log.warn("[Worker] sshExecutor 队列 {}/{} 超过 {}% 阈值, 本轮 poll 暂停",
                    queueSize, queueCapacity, thresholdPct);
            return;
        }

        List<Task> tasks = taskService.findPending(batchSize);
        if (tasks.isEmpty()) {
            return;
        }
        log.debug("[Worker] 拉取 {} 个 PENDING 任务", tasks.size());
        for (Task task : tasks) {
            taskWorkerExecutor.execute(() -> execute(task));
        }
    }

    /**
     * Worker 入口: 抢锁 → 取消检测 → 反序列化 → 执行 → 写 item → 汇总.
     */
    public void execute(Task task) {
        try {
            // 1. 抢锁 (CAS 乐观条件), 同步填 started_at (UTC)
            if (!taskService.claimRunning(task.getId(), Instant.now())) {
                log.debug("[Worker] 任务已被其他 Worker 抢走: id={}", task.getId());
                return;
            }

            // 2. 取消检测 (抢到 RUNNING 后立刻 re-read)
            Task fresh = taskService.getById(task.getId());
            if (fresh.getStatus() == TaskStatus.CANCELLED) {
                log.info("[Worker] 任务已被用户取消, 跳过: id={}", task.getId());
                return;
            }

            // 3. 通用分发 (Registry 查 op; findRequiredTyped 因为 op 必须存在 —
            //    数据/代码不一致直接抛 IllegalStateException, 泛型擦除到 <SshOperationConfig,
            //    OperationSummary> 让 pipeline.execute 不用再 cast)
            SshOperation<SshOperationConfig, OperationSummary> op = registry
                    .<SshOperationConfig, OperationSummary>findRequiredTyped(task.getOpName());

            // 4. 反序列化 config_json (polymorphic, 与 SshExecuteController 同款)
            SshOperationConfig config = deserializeConfig(task.getConfigJson());

            // 5. 构造 OperationContext (覆盖 timeout + 透传 attributes)
            OperationContext ctx = buildContext(task);

            // 6. 执行 (复用现有 Pipeline)
            Instant start = Instant.now();
            OperationSummary summary = pipeline.execute(op, config, ctx);

            // 7. 委托 op 自定义 itemWriter 写 item (替代原通用 writeItems)
            @SuppressWarnings("unchecked")
            TaskItemWriter<SshOperationConfig> writer =
                    (TaskItemWriter<SshOperationConfig>) op.itemWriter();
            if (writer != null) {
                try {
                    writer.write(task, summary.getTaskResults(), config);
                } catch (Exception e) {
                    log.error("[Worker] itemWriter 写入失败: taskId={}, op={}",
                            task.getId(), task.getOpName(), e);
                }
            }

            // 8. 汇总 task (用 summary 的 successCount/failedCount)
            task.setSuccessCount((int) summary.successCount());
            task.setFailedCount((int) summary.failedCount());
            task.setSkippedCount(countSkipped(summary));
            task.setStatus(deriveFinalStatus(summary));
            task.setStartedAt(start);
            task.setFinishedAt(Instant.now());
            taskService.markFinished(task);

            log.info("[Worker] 任务完成: id={}, op={}, success={}, failed={}, elapsedMs={}",
                    task.getId(), task.getOpName(), task.getSuccessCount(),
                    task.getFailedCount(),
                    task.getFinishedAt().toEpochMilli() - start.toEpochMilli());

        } catch (Exception e) {
            log.error("[Worker] 任务异常: id={}, op={}", task.getId(), task.getOpName(), e);
            task.setStatus(TaskStatus.FAILED);
            task.setErrorMessage(truncate(e.getMessage(), 500));
            task.setFinishedAt(Instant.now());
            try {
                taskService.markFinished(task);
            } catch (Exception me) {
                log.error("[Worker] 标记 FAILED 失败: id={}", task.getId(), me);
            }
        }
    }

    private SshOperationConfig deserializeConfig(String configJson) {
        // config_json 已含 @type 字段 (TaskServiceImpl.submit 写入时注入),
        // Jackson 多态反序列化能正确选到子类
        SshOperationConfig config = JsonUtils.fromJson(configJson,
                new TypeReference<SshOperationConfig>() {});
        if (config == null) {
            throw new IllegalStateException("config_json 反序列化失败: " + configJson);
        }
        return config;
    }

    private OperationContext buildContext(Task task) {
        OperationContext.OperationContextBuilder builder = OperationContext.system().toBuilder()
                .operator(task.getOperator() != null ? task.getOperator() : DemoConstants.DEMO_OPERATOR);
        if (task.getTimeoutSec() != null) {
            builder.timeout(Duration.ofSeconds(task.getTimeoutSec()));
        }
        return builder.build();
    }

    private TaskStatus deriveFinalStatus(OperationSummary summary) {
        long success = summary.successCount();
        long failed = summary.failedCount();
        if (failed == 0 && success > 0) return TaskStatus.SUCCESS;
        if (success == 0 && failed > 0) return TaskStatus.FAILED;
        return TaskStatus.PARTIAL;
    }

    private int countSkipped(OperationSummary summary) {
        if (summary.getTaskResults() == null) return 0;
        return (int) summary.getTaskResults().stream()
                .map(TaskOutcome::result)
                .filter(r -> r.failureReason() != null && r.failureReason().startsWith("SKIPPED:"))
                .count();
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}