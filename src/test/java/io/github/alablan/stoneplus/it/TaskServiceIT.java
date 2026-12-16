package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.dto.SubmitTaskRequest;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link io.github.alablan.stoneplus.task.service.impl.TaskServiceImpl} IT.
 * <p>
 * 重点: 提交, claimRunning CAS 抢占 (并发), 状态机, cancel, retry.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        // 部分 case 涉及"已 PENDING 的 task 被 Worker claim"的竞态, 需 @Scheduled 自动 poll
        "stone-plus.task.worker.scheduler-enabled=true"
})
class TaskServiceIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @Test
    @DisplayName("submit: 合法请求 -> PENDING, 配置 JSON 含 @type")
    void submitValid() {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(List.of());

        Task task = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of("trigger", "manual"));
        assertThat(task.getId()).isNotNull();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(task.getOpName()).isEqualTo("checkSsh");
        assertThat(task.getConfigJson()).contains("\"@type\":\"checkSsh\"");
    }

    @Test
    @DisplayName("submit: 未知 opName -> BusinessException(TASK_OPERATION_NOT_FOUND)")
    void submitUnknownOp() {
        CheckSshConfig config = new CheckSshConfig();
        SubmitTaskRequest req = SubmitTaskRequest.builder()
                .opName("nonexistent")
                .config(config)
                .triggerType(TaskTriggerType.MANUAL)
                .operator("tester")
                .build();
        assertThatThrownBy(() -> taskService.submit(req))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("submit: MANUAL 类型缺 operator -> 400")
    void submitManualRequiresOperator() {
        CheckSshConfig config = new CheckSshConfig();
        SubmitTaskRequest req = SubmitTaskRequest.builder()
                .opName(checkSshOp.name())
                .config(config)
                .triggerType(TaskTriggerType.MANUAL)
                .operator(null)
                .build();
        assertThatThrownBy(() -> taskService.submit(req))
                .hasMessageContaining("operator");
    }

    @Test
    @DisplayName("claimRunning: 5 线程抢同一 PENDING task, 只有 1 个成功")
    void claimRunningCas() throws Exception {
        CheckSshConfig config = new CheckSshConfig();
        Task task = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());

        int threadCount = 5;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    boolean got = taskService.claimRunning(task.getId(), Instant.now());
                    if (got) successCount.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await();
        pool.shutdown();

        assertThat(successCount.get())
                .as("CAS 抢锁应只 1 个线程成功")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("findPending: FIFO 顺序 (按 create_time 升序)")
    void findPendingFifo() throws Exception {
        CheckSshConfig config = new CheckSshConfig();
        Task t1 = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());
        Thread.sleep(50);
        Task t2 = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());
        Thread.sleep(50);
        Task t3 = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());

        // 注意: worker 也在 200ms 内 poll, 可能抢走 task
        // 所以不假设返回 list 长度恰好 3, 只验证 3 个 task 的相对顺序
        List<Task> pending = taskService.findPending(10);
        List<String> pendingIds = pending.stream().map(Task::getId).toList();

        // 提取我创建的 3 个 id 在 pending 里的索引位置
        int i1 = pendingIds.indexOf(t1.getId());
        int i2 = pendingIds.indexOf(t2.getId());
        int i3 = pendingIds.indexOf(t3.getId());

        if (i1 >= 0 && i2 >= 0 && i3 >= 0) {
            // 都被 worker 抢到前查到, 顺序应是 t1 < t2 < t3
            assertThat(i1).isLessThan(i2);
            assertThat(i2).isLessThan(i3);
        }
        // 至少有一个还在 PENDING (证明 submit 真插了 PENDING 行)
        assertThat(i1 >= 0 || i2 >= 0 || i3 >= 0)
                .as("至少一个 task 还在 PENDING (说明 submit 落库成功)")
                .isTrue();
    }

    @Test
    @DisplayName("cancel: PENDING 状态 -> CANCELLED, findPending 不会再拉到")
    void cancelPending() {
        CheckSshConfig config = new CheckSshConfig();
        Task task = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());

        taskService.cancel(task.getId());

        Task after = taskService.getById(task.getId());
        assertThat(after.getStatus()).isEqualTo(TaskStatus.CANCELLED);

        // findPending 不再拉出
        List<Task> pending = taskService.findPending(10);
        assertThat(pending).extracting(Task::getId).doesNotContain(task.getId());
    }

    @Test
    @DisplayName("cancel: SUCCESS 状态 -> 不可取消")
    void cancelSuccessFails() {
        CheckSshConfig config = new CheckSshConfig();
        Task task = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());
        // 手动 markFinished
        task.setStatus(TaskStatus.SUCCESS);
        task.setFinishedAt(Instant.now());
        taskService.markFinished(task);

        assertThatThrownBy(() -> taskService.cancel(task.getId()))
                .hasMessageContaining("不可取消");
    }

    @Test
    @DisplayName("retry: FAILED 状态 -> 新建 PENDING, retry_count=1")
    void retryFailed() {
        CheckSshConfig config = new CheckSshConfig();
        Task original = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());
        original.setStatus(TaskStatus.FAILED);
        original.setFinishedAt(Instant.now());
        taskService.markFinished(original);

        Task retried = taskService.retry(original.getId(), "retryer");
        assertThat(retried.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(retried.getRetryCount()).isEqualTo(1);
        assertThat(retried.getConfigJson()).isEqualTo(original.getConfigJson());
        assertThat(retried.getOperator()).isEqualTo("retryer");
    }

    @Test
    @DisplayName("retry: 超过 max_retry 不可重试")
    void retryExceedsMax() {
        CheckSshConfig config = new CheckSshConfig();
        Task original = taskService.submitManual(checkSshOp.name(), config, "tester", 0, Map.of());
        // markFinished 不写 retryCount/maxRetry, 这里用 LambdaUpdateWrapper 模拟
        taskMapper.update(null, new LambdaUpdateWrapper<Task>()
                .eq(Task::getId, original.getId())
                .set(Task::getStatus, TaskStatus.FAILED)
                .set(Task::getMaxRetry, 1)
                .set(Task::getRetryCount, 1)
                .set(Task::getFinishedAt, Instant.now()));

        assertThatThrownBy(() -> taskService.retry(original.getId(), "tester"))
                .hasMessageContaining("已达最大重试次数");
    }
}
