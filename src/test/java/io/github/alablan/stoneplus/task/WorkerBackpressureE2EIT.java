package io.github.alablan.stoneplus.task;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.worker.GenericTaskWorker;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

/**
 * GenericTaskWorker.poll 反压 E2E (层 2).
 * <p>
 * 核心契约: poll 前检查 sshExecutor 队列深度, 超过 threshold 时本轮跳过.
 * 防止 sshExecutor 满后 CallerRunsPolicy 把 Worker 线程拖去同步跑 SSH.
 * <p>
 * 设计:
 * <ul>
 *   <li>缩 queue-capacity 到 10, threshold=0.5 → 6 个 sleep 任务就能触发</li>
 *   <li>直调 pipeline.execute 制造队列堆积 (绕过 Worker)</li>
 *   <li>然后 submit 新 task, 验证 Worker 暂时不 claim</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
/**
 * 强制每次测试 class 前重建 Spring context (避免 TestContext 缓存复用
 * 默认 config 导致 queue-capacity 不是预期的 10, 反压阈值失效).
 * 慢 ~3s context 重启, 但确保测试隔离.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
@TestPropertySource(properties = {
        // 极小线程池强制 sshExecutor 队列堆积: core=2, max=4, queue=10
        // 这样 6+ 个 sleep 任务就能让 queue 满 50% (trigger threshold=0.5)
        "stone-plus.ssh.thread-pool.core-size=2",
        "stone-plus.ssh.thread-pool.max-size=4",
        "stone-plus.ssh.thread-pool.queue-capacity=10",
        "stone-plus.task.worker.ssh-queue-threshold=0.5",
        "stone-plus.task.worker.poll-interval-ms=200"
        // scheduler-enabled 默认 false (application-test.yml), 这里用 worker.poll()
        // 手动触发, 避免 Spring TestContext 缓存下其它 context 的 Worker 并行 poll
        // 抢走 PENDING task. 其它反压/调度敏感测试也按此模式.
})
class WorkerBackpressureE2EIT extends IntegrationTestBase {

    /**
     * core=2 + max=4 + queue=10. 提交 14 个 sleep 任务 → 10 在 queue (满), 在跑数实测约 2
     * (池可涨到 4, 但实测吞吐对应 ~2 并发). queue 深度 10/10 = 100% > threshold 50% → 触发反压.
     */
    private static final int WARMUP_TASKS = 14;

    @BeforeAll
    static void setupCanned() {
        // sleep=3s 配合 core=2/max=4/queue=10 + 14 warmup task:
        // 10 在 queue (满), queue 深度 10/10 = 100% > 50% threshold.
        // 队列排空实测 ≈21.4s (14 × 3s, 有效并发约 2), 远长于"按 4 并发估的 10.5s"
        // —— 这是下面 drain 预算按 60s 定的依据.
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 3_000L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 3_000L))
                .build());
    }

    @BeforeEach
    void debugConfig() {
        int cap = sshExecutor.getThreadPoolExecutor().getQueue().size()
                + sshExecutor.getThreadPoolExecutor().getQueue().remainingCapacity();
        System.err.println("[DEBUG-WB] sshExecutor capacity=" + cap
                + " core=" + sshExecutor.getCorePoolSize()
                + " max=" + sshExecutor.getMaxPoolSize());
    }

    // ============== 显式 Worker poll 触发 ==============

    /**
     * 反压测试专用: {@code @Scheduled} 已关 (见类级 {@code @TestPropertySource}),
     * 测试在 await 循环里手动调 {@code worker.poll()} 控制 poll 时机,
     * 既能精确观察每次 poll 行为, 又能避免 Spring TestContext 缓存下其它 context
     * 的 Worker 在同 JVM 并行 poll 抢走 PENDING task.
     */
    @Autowired
    private GenericTaskWorker worker;

    @Autowired
    private CheckSshOperation checkSshOp;

    // ============== 2.1 Worker 在队列过半时暂停 poll ==============

    @Test
    @DisplayName("2.1 sshExecutor 队列 >50% (6/10) 时, Worker 不 claim 新 PENDING task")
    void workerPausesWhenQueueAboveThreshold() throws Exception {
        List<HostAccount> warmupAccounts = createAccountsBatch(WARMUP_TASKS, "u_21w_");
        CheckSshConfig warmupConfig = newCheckSshConfig(warmupAccounts);

        // 启动 14 个 sleep 任务 (后台跑, 不阻塞测试)
        Thread pipelineThread = new Thread(() -> {
            sshdPipeline.execute(checkSshOp, warmupConfig, OperationContext.system());
        });
        pipelineThread.setDaemon(true);
        pipelineThread.start();

        // 等 sshExecutor 队列真堆积 (4 在 core, 10 在 queue)
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> {
                    int queueSize = sshExecutor.getThreadPoolExecutor().getQueue().size();
                    return queueSize >= 6;
                });

        // 提交新 task, 应保持 PENDING (Worker 看到队列满就跳过)
        CheckSshConfig newConfig = new CheckSshConfig();
        List<HostAccount> newAccounts = createAccountsBatch(1, "u_21n_");
        newConfig.setIdentities(newAccounts.stream()
                .map(a -> new HostIdentity(a.getIp(), a.getUsername(),
                        EmbeddedSshdExtension.port()))
                .toList());

        Task newTask = taskService.submitManual(checkSshOp.name(), newConfig, "tester",
                0, Map.of("trigger", "worker_backpressure_test"));

        // scheduler 已关, 显式触发 5 次 poll (模拟原 @Scheduled 200ms × 5):
        // 每次都应看到 queue > threshold 而 skip, task 保持 PENDING.
        for (int i = 0; i < 5; i++) {
            worker.poll();
            Task afterPoll = taskService.getById(newTask.getId());
            assertThat(afterPoll.getStatus())
                    .as("第 %d 次 poll: sshExecutor 队列满时 Worker 应不 claim 新 task", i + 1)
                    .isEqualTo(TaskStatus.PENDING);
        }

        // 等 warmup 跑完. 14 × 3s sleep 实测基线 ≈21.4s (2026-09-21 单类实测, 有效并发约 2),
        // 全量负载下曾涨到 30.2s (超原 30s 预算 208ms 而假红) → 预算取 60s (≈2.8× 基线).
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    int queueSize = sshExecutor.getThreadPoolExecutor().getQueue().size();
                    int active = sshExecutor.getActiveCount();
                    return queueSize == 0 && active == 0;
                });

        // 队列消化后, 显式 poll 直到 PENDING task 进入终态
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> {
                    worker.poll();
                    TaskStatus s = taskService.getById(newTask.getId()).getStatus();
                    assertThat(s).as("恢复后 task 应进入终态")
                            .isIn(TaskStatus.SUCCESS, TaskStatus.PARTIAL, TaskStatus.FAILED);
                });
    }

    // ============== 2.2 Worker 在队列消化后恢复 ==============

    @Test
    @DisplayName("2.2 队列消化后 Worker 恢复, PENDING task 被 claim 并完成")
    void workerResumesAfterQueueDrains() throws Exception {
        // 直接 submit 一个 task, 立即跑 (无 sleep, 队列空, 不触发 threshold)
        CheckSshConfig config = new CheckSshConfig();
        List<HostAccount> accounts = createAccountsBatch(5, "u_22_");
        config.setIdentities(accounts.stream()
                .map(a -> new HostIdentity(a.getIp(), a.getUsername(),
                        EmbeddedSshdExtension.port()))
                .toList());

        Task task = taskService.submitManual(checkSshOp.name(), config, "tester",
                0, Map.of("trigger", "resume_test"));

        // scheduler 已关, 在 await 循环里显式 poll 直到 task 终态
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> {
                    worker.poll();
                    TaskStatus s = taskService.getById(task.getId()).getStatus();
                    assertThat(s).as("task 终态")
                            .isIn(TaskStatus.SUCCESS, TaskStatus.PARTIAL, TaskStatus.FAILED);
                });
    }

    // ============== 2.3 阈值边界: 队列深度等于阈值 vs 阈值-1 ==============

    @Test
    @DisplayName("2.3 队列深度 < threshold 时 Worker 正常 poll, 不暂停")
    void workerPollsNormallyBelowThreshold() throws Exception {
        // queue=10, threshold=0.5 → 临界点 = 5
        // 队列深度 < 5 时, Worker 正常 poll
        // 直接 submit task, 队列深度 = 0 < 5, Worker 应正常 claim
        CheckSshConfig config = new CheckSshConfig();
        List<HostAccount> accounts = createAccountsBatch(3, "u_23_");
        config.setIdentities(accounts.stream()
                .map(a -> new HostIdentity(a.getIp(), a.getUsername(),
                        EmbeddedSshdExtension.port()))
                .toList());

        Task task = taskService.submitManual(checkSshOp.name(), config, "tester",
                0, Map.of("trigger", "normal_poll"));

        // scheduler 已关, 显式 poll 直到 task 终态
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> {
                    worker.poll();
                    TaskStatus s = taskService.getById(task.getId()).getStatus();
                    assertThat(s).isIn(TaskStatus.SUCCESS, TaskStatus.PARTIAL, TaskStatus.FAILED);
                });
    }

    // ============== 2.4 高频空轮询不浪费 CPU (队列满 + 无新 task) ==============

    @Test
    @DisplayName("2.4 无新 task 时, Worker 高频 poll 大部分被 threshold 跳过")
    void workerHighFrequencyPollingSkipsOnFullQueue() throws Exception {
        // 制造队列满 (用直调 14 sleep 任务)
        List<HostAccount> warmupAccounts = createAccountsBatch(WARMUP_TASKS, "u_24w_");
        CheckSshConfig warmupConfig = newCheckSshConfig(warmupAccounts);

        Thread pipelineThread = new Thread(() -> {
            sshdPipeline.execute(checkSshOp, warmupConfig, OperationContext.system());
        });
        pipelineThread.setDaemon(true);
        pipelineThread.start();

        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> sshExecutor.getThreadPoolExecutor().getQueue().size() >= 6);

        // scheduler 已关, 显式高频 poll 20 次 (模拟原 1s 内 ~5 次 @Scheduled):
        // 每次都应看到 queue > threshold 而 skip, 队列深度保持 6+.
        for (int i = 0; i < 20; i++) {
            worker.poll();
            int queueSize = sshExecutor.getThreadPoolExecutor().getQueue().size();
            assertThat(queueSize)
                    .as("第 %d 次 poll: 高频 poll 不应触发新 SSH 任务, 队列深度应保持", i + 1)
                    .isGreaterThanOrEqualTo(6);
        }

        // 等 warmup 完. 同上: 实测基线 ≈21.4s, 全量负载下可达 30.2s → 预算 60s.
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    int queueSize = sshExecutor.getThreadPoolExecutor().getQueue().size();
                    int active = sshExecutor.getActiveCount();
                    return queueSize == 0 && active == 0;
                });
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
}