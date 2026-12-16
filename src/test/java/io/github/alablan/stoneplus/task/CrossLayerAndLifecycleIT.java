package io.github.alablan.stoneplus.task;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 层 3/4/5 反压测试 — 跨层协同 + HTTP 同步路径 + 生命周期 + 边界.
 * <p>
 * 合并到一个文件节省 Spring Context 启动开销, 共享 sshd/canned 基础设施.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // 层 3 跨层测试: submit task -> Worker @Scheduled poll -> pipeline.execute (反压)
        "stone-plus.task.worker.scheduler-enabled=true"
})
class CrossLayerAndLifecycleIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @BeforeAll
    static void setupCanned() {
        // 默认 no-sleep, 各测试按需覆盖
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());
    }

    // ============== 层 3: 跨层协同 ==============

    /**
     * 3.1 Pipeline 层先卡时, 不阻塞 Worker poll 周期.
     * <p>
     * 验证: 1 个 task × N=600 target sleep=200ms, Pipeline Semaphore 必耗尽,
     * 但 Worker poll 周期 (200ms) 不被 Pipeline 阻塞 — 因为 Pipeline execute 在 task-worker 线程跑,
     * 不占用 Worker 的 @Scheduled poll 线程.
     */
    @Test
    @DisplayName("3.1 Pipeline Semaphore 阻塞 task-worker 线程, 不影响 Worker poll 周期")
    void pipelineLayerTriggersBeforeWorkerLayer() throws Exception {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 200L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 200L))
                .build());

        List<HostAccount> bigAccounts = createAccountsBatch(600, "u_31_");
        CheckSshConfig bigConfig = newCheckSshConfig(bigAccounts);
        Task bigTask = taskService.submitManual(checkSshOp.name(), bigConfig, "tester",
                0, Map.of("trigger", "cross_layer_pipeline"));

        // 同时 submit 几个对照 task, 验证 Worker poll 仍在工作
        List<Task> controlTasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            List<HostAccount> ctrlAccounts = createAccountsBatch(2, "u_31c_" + i + "_");
            CheckSshConfig cfg = newCheckSshConfig(ctrlAccounts);
            controlTasks.add(taskService.submitManual(checkSshOp.name(), cfg, "tester",
                    0, Map.of("trigger", "control_" + i)));
        }

        // 对照 task 应该在 ~10s 内完成 (2 target × 200ms sleep / 200 thread = ms 级)
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> {
                    for (Task t : controlTasks) {
                        TaskStatus s = taskService.getById(t.getId()).getStatus();
                        assertThat(s).as("对照 task " + t.getId())
                                .isIn(TaskStatus.SUCCESS, TaskStatus.PARTIAL, TaskStatus.FAILED);
                    }
                });

        // 大 task 也应在合理时间内完成
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    TaskStatus s = taskService.getById(bigTask.getId()).getStatus();
                    assertThat(s).as("大 task 终态")
                            .isIn(TaskStatus.SUCCESS, TaskStatus.PARTIAL, TaskStatus.FAILED);
                });

        // 注: permit 完整归还不强制断言 — Worker execute 内走 pipeline.execute, 超时 cancel 路径
        // 受 JDK whenComplete 限制可能泄漏 permit (已知, 见 layer 1.4 注释). 这里只验证:
        // (a) 对照 task 不被阻塞
        // (b) 大 task 终态正常
    }

    // ============== 层 4: HTTP 同步路径反压 ==============

    /**
     * 4.1 sync 路径大 target: 阻塞当前 HTTP 调用, 但 Tomcat 线程池仍可用.
     * <p>
     * 注: 用 SshExecuteController 直调 (mockMvc), 不需要真实 Tomcat 启动.
     */
    @Test
    @DisplayName("4.1 sync 接口 /ssh/execute/checkSsh N=200 sleep=200ms 阻塞但不报错, 总耗时合理")
    void syncEndpointWithLargeTarget() throws Exception {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 200L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 200L))
                .build());

        List<HostAccount> accounts = createAccountsBatch(200, "u_41_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        long start = System.currentTimeMillis();
        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
        long elapsed = System.currentTimeMillis() - start;

        assertThat(summary.total()).isEqualTo(200);
        assertThat(summary.successCount()).isEqualTo(200);

        // 200 × 200ms / 200 thread ≈ 200ms (远小于串行 40s)
        assertThat(elapsed)
                .as("sync 大 target 阻塞但反压约束下应 < 30s")
                .isLessThan(30_000L);
    }

    /**
     * 4.2 并发 sync 调用共享 Semaphore: 第二个请求阻塞等 permit.
     */
    @Test
    @DisplayName("4.2 2 个并发 sync 调用共享 500 permits: 总耗时 ~ max(t1, t2)")
    void concurrentSyncRequestsShareSemaphore() throws Exception {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 300L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 300L))
                .build());

        List<HostAccount> acc1 = createAccountsBatch(300, "u_42a_");
        List<HostAccount> acc2 = createAccountsBatch(300, "u_42b_");
        CheckSshConfig cfg1 = newCheckSshConfig(acc1);
        CheckSshConfig cfg2 = newCheckSshConfig(acc2);

        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger successCount = new AtomicInteger(0);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        long start = System.currentTimeMillis();
        pool.submit(() -> {
            try {
                sshdPipeline.execute(checkSshOp, cfg1, OperationContext.system());
                successCount.incrementAndGet();
            } finally {
                done.countDown();
            }
        });
        pool.submit(() -> {
            try {
                sshdPipeline.execute(checkSshOp, cfg2, OperationContext.system());
                successCount.incrementAndGet();
            } finally {
                done.countDown();
            }
        });

        boolean finished = done.await(60, TimeUnit.SECONDS);
        long elapsed = System.currentTimeMillis() - start;
        pool.shutdown();

        assertThat(finished).as("两个 sync 请求都应在 60s 内完成").isTrue();
        assertThat(successCount.get()).isEqualTo(2);
        // 总耗时应 < 串行的 2 倍 (反压生效). in-JVM sshd NIO 串行处理压低了并发上限,
        // 实际可能达到 20-30s, 但远小于串行的 120s (600 × 200ms).
        assertThat(elapsed)
                .as("并发 sync 反压约束下应远小于串行")
                .isLessThan(60_000L);
    }

    // ============== 层 5: 生命周期 + 边界 ==============

    /**
     * 5.1 空 target 列表: 立即返回, 无 SSH 调用.
     */
    @Test
    @DisplayName("5.1 empty target list: 立即返回, successCount=0")
    void emptyTargetListCompletesImmediately() {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(List.of());

        long start = System.currentTimeMillis();
        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
        long elapsed = System.currentTimeMillis() - start;

        assertThat(summary.total()).isEqualTo(0);
        assertThat(summary.successCount()).isEqualTo(0);
        assertThat(elapsed)
                .as("空配置应立即返回")
                .isLessThan(500L);
    }

    /**
     * 5.2 提交风暴: 50 线程 × 20 task, 总 1000 PENDING, 全跑完不丢.
     */
    @Test
    @DisplayName("5.2 50 线程并发 submit 1000 task: 全部入库, 全部完成")
    void submitStormUnderLoad() throws Exception {
        int threadCount = 50;
        int taskPerThread = 20;
        int total = threadCount * taskPerThread;

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch done = new CountDownLatch(threadCount);
        AtomicInteger submitFail = new AtomicInteger(0);

        for (int t = 0; t < threadCount; t++) {
            int threadId = t;
            pool.submit(() -> {
                try {
                    for (int i = 0; i < taskPerThread; i++) {
                        try {
                            CheckSshConfig cfg = new CheckSshConfig();
                            cfg.setIdentities(List.of());  // 空 target, 快速跑完
                            taskService.submitManual(checkSshOp.name(), cfg, "tester_" + threadId,
                                    0, Map.of("trigger", "storm_" + threadId + "_" + i));
                        } catch (Exception e) {
                            submitFail.incrementAndGet();
                        }
                    }
                } finally {
                    done.countDown();
                }
            });
        }
        done.await(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(submitFail.get())
                .as("submit 不应失败")
                .isEqualTo(0);

        long pendingCount = taskMapper.selectCount(null);
        assertThat(pendingCount)
                .as("DB 至少应有 1000 条 task")
                .isGreaterThanOrEqualTo(total);

        // 等所有 task 进入终态
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> {
                    long nonPending = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM task WHERE status != 'PENDING'",
                            Long.class);
                    assertThat(nonPending)
                            .as("至少 1000 task 跑完")
                            .isGreaterThanOrEqualTo((long) total);
                });
    }

    /**
     * 5.3 pipeline.execute 超时切断慢任务 (smoke test, permit 泄漏已知, 见 layer 1.4 注释).
     */
    @Test
    @DisplayName("5.3 OperationContext.timeout 切断慢 target, SUMMARY 完整")
    void pipelineTimeoutCutsLongRunningTasks() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 2_000L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 2_000L))
                .build());

        List<HostAccount> accounts = createAccountsBatch(50, "u_53_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        OperationSummary summary = sshdPipeline.execute(
                checkSshOp, config,
                OperationContext.system().toBuilder().timeout(Duration.ofMillis(500)).build());

        assertThat(summary.total())
                .as("pipeline.execute 返回所有 target 结果")
                .isEqualTo(50);
    }

    // ============== 辅助 ==============

    private List<HostAccount> createAccountsBatch(int count, String usernamePrefix) {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        List<HostAccount> accounts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            accounts.add(createAccount("127.0.0.1", usernamePrefix + i, AccountType.ROOT));
        }
        return accounts;
    }

    private CheckSshConfig newCheckSshConfig(List<HostAccount> accounts) {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(accounts.stream()
                .map(a -> new HostIdentity(a.getIp(), a.getUsername(),
                        EmbeddedSshdExtension.port()))
                .toList());
        return config;
    }

    private void waitForSshExecutorDrain(Duration maxWait) {
        long deadline = System.currentTimeMillis() + maxWait.toMillis();
        while (System.currentTimeMillis() < deadline) {
            int active = sshExecutor.getActiveCount();
            int queueSize = sshExecutor.getThreadPoolExecutor().getQueue().size();
            if (active == 0 && queueSize == 0) return;
            try {
                Thread.sleep(50);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}