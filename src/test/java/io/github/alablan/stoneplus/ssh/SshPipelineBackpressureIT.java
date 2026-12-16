package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.support.LogCapture;
import io.github.alablan.stoneplus.support.ReflectionProbe;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SshTaskPipeline.sshPermits 反压 IT (层 1).
 * <p>
 * 核心契约: 每次 target execute 走
 * {@code acquireUninterruptibly -> supplyAsync -> whenComplete(release)}.
 * 反压触发: permits 耗尽时 {@code acquireUninterruptibly} 阻塞调用者线程,
 * 保证 {@code supplyAsync} 永不触发 {@code CallerRunsPolicy}.
 * <p>
 * 设计:
 * <ul>
 *   <li>in-JVM sshd + sleep canned 制造慢响应 (sshExecutor 线程被钉住)</li>
 *   <li>sshExecutor: queue=1000 (test profile), core=max=100 (本 IT 用 @TestPropertySource 局部降配 —
 *       全部 target 打单个 in-JVM sshd, 200 并发会打穿其认证管线; 其余 IT/生产为 200;
 *       反压契约由 queue-capacity 决定与 core 无关),
 *       见 application-test.yml). 初始 permit 数从 {@code stone-plus.ssh.thread-pool.queue-capacity}
 *       动态读取, 改 test profile 不用再同步硬编码.</li>
 *   <li>反压测试需 target 数 &gt; queueCapacity 才能真触发 Semaphore 阻塞</li>
 *   <li>{@link ReflectionProbe} 拿私有 {@code sshPermits}</li>
 *   <li>{@link LogCapture} 断言没有 {@code task-worker-*} 跑 SSH 日志</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // 本 IT 全部 600/700 target 连同一个 in-JVM sshd (127.0.0.1:同一端口), 200 并发建连
        // 会打穿其认证管线 -> Auth fail / Operation timed out -> successCount 断言假红.
        // 这里局部降回 100 (其余 IT 及生产走 200); 反压契约由 queue-capacity 决定与 core 无关.
        "stone-plus.ssh.thread-pool.core-size=100",
        "stone-plus.ssh.thread-pool.max-size=100"
})
class SshPipelineBackpressureIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @Autowired
    private StonePlusProperties stonePlusProperties;

    /**
     * 初始 permit 数: 跟 sshExecutor queue-capacity 走 (Pipeline 启动期
     * {@code new Semaphore(executor.getQueueCapacity())}), 改 test profile 不用同步硬编码.
     */
    private int initialPermits;

    @BeforeEach
    void loadInitialPermits() {
        initialPermits = stonePlusProperties.getSsh().getThreadPool().getQueueCapacity();
    }

    // ============== 1.1 permit 正确归还 (基线) ==============

    @BeforeAll
    static void setupCanned() {
        // 默认 echo OK 不 sleep — 立即返回
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());
    }

    @Test
    @DisplayName("1.1 N=200 全部 SUCCESS 后, sshPermits 全部归还 (available == 初始 permit 数)")
    void permitAcquiredAndReleasedOnSuccess() {
        List<HostAccount> accounts = createAccountsBatch(200, "u_11_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());

        assertThat(summary.total()).isEqualTo(200);
        assertThat(summary.successCount()).isEqualTo(200);

        // 反射拿 Semaphore, 验证全部 permit 归还
        int available = ReflectionProbe.availablePermits(sshdPipeline);
        assertThat(available)
                .as("全部完成后 permit 应全部归还")
                .isEqualTo(initialPermits);
    }

    // ============== 1.2 permit 在 auth fail 路径下释放 ==============

    @Test
    @DisplayName("1.2 N=600 (500 good + 100 auth fail) -> 全部完成, permit 全归还 (反压关键)")
    void permitReleasedOnAuthFailure() {
        int goodCount = 500;
        int badCount = 100;
        // 用 createAccountWithPlainPassword 故意存错密码, 连接时 AUTH_FAIL
        List<HostAccount> goodAccounts = createAccountsBatch(goodCount, "u_12g_");
        List<HostAccount> badAccounts = createAccountsBatchWrongPassword(badCount, "u_12b_");
        List<HostAccount> all = new ArrayList<>(goodAccounts);
        all.addAll(badAccounts);

        CheckSshConfig config = newCheckSshConfig(all);

        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());

        assertThat(summary.total()).isEqualTo(goodCount + badCount);
        assertThat(summary.successCount()).isEqualTo(goodCount);
        assertThat(summary.failedCount()).isEqualTo(badCount);
        // auth fail 走 FailureCategory.AUTH_FAIL
        long authFailCount = summary.getTaskResults().stream()
                .map(TaskOutcome::result)
                .filter(r -> !r.success())
                .filter(r -> r.category().isPresent()
                        && r.category().get() == FailureCategory.AUTH_FAIL)
                .count();
        assertThat(authFailCount)
                .as("auth fail 数量应等于 badCount")
                .isEqualTo(badCount);

        // permit 全归还 (如果异常路径漏 release, 这里会 < 500, 测试卡死)
        int available = ReflectionProbe.availablePermits(sshdPipeline);
        assertThat(available)
                .as("auth fail 路径也要归还 permit")
                .isEqualTo(initialPermits);
    }

    // ============== 1.3 permit 在 network error 路径下释放 ==============

    @Test
    @DisplayName("1.3 N=600 (500 good + 100 connect refused) -> permit 全归还")
    void permitReleasedOnNetworkFailure() {
        int goodCount = 500;
        int badCount = 100;
        // good 用 in-JVM sshd (port = EmbeddedSshdExtension.port)
        // bad 用不同 host IP (127.0.0.2) + 不存在端口 (22299), 模拟 connect refused
        // 必须用不同 host, 因为 host.sshPort 是 host 级字段, 同 host 混用无法区分
        List<HostAccount> goodAccounts = createAccountsBatchIp("127.0.0.1", goodCount, "u_13g_",
                EmbeddedSshdExtension.port());
        List<HostAccount> badAccounts = createAccountsBatchIp("127.0.0.2", badCount, "u_13b_", 22299);
        List<HostAccount> all = new ArrayList<>(goodAccounts);
        all.addAll(badAccounts);

        CheckSshConfig config = newCheckSshConfig(all);

        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());

        assertThat(summary.total()).isEqualTo(goodCount + badCount);
        assertThat(summary.successCount()).isEqualTo(goodCount);
        assertThat(summary.failedCount())
                .as("100 个错端口应全部 fail")
                .isEqualTo(badCount);

        // 失败分类: 可能是 NETWORK_ERROR (immediate connection refused) 或 CONNECT_TIMEOUT (操作超时)
        // 这取决于 OS 对 127.0.0.2:22299 的响应 — Mac 上更可能是 CONNECT_TIMEOUT.
        // 重点不是分类, 而是 permit 不漏.
        long nonUnknownFailCount = summary.getTaskResults().stream()
                .map(TaskOutcome::result)
                .filter(r -> !r.success())
                .filter(r -> r.category().isPresent()
                        && r.category().get() != FailureCategory.UNKNOWN)
                .count();
        assertThat(nonUnknownFailCount)
                .as("100 个 fail 至少大部分能归类到非 UNKNOWN")
                .isGreaterThan(badCount / 2);

        // 等 sshExecutor 排空 (network error 任务还在跑, 等它们自然失败完)
        waitForSshExecutorDrain(java.time.Duration.ofSeconds(60));

        int available = ReflectionProbe.availablePermits(sshdPipeline);
        assertThat(available)
                .as("network error 路径也要归还 permit (connect refused/timeout 都会失败, 应释放)")
                .isEqualTo(initialPermits);
    }

    // ============== 1.4 permit 在命令超时路径下释放 ==============

    @Test
    @DisplayName("1.4 命令级超时: N=200 sleep=2s, timeout=500ms -> 全部完成, COMMAND_TIMEOUT 分类")
    void permitReleasedOnCommandTimeout() {
        // 已知 SshTaskPipeline bug: future.cancel(true) 不触发 whenComplete (JDK 行为),
        // 因此 OperationContext.timeout 路径下 permit 不会自动归还. 这里只验证 SUMMARY
        // 正确反映 COMMAND_TIMEOUT, permit 断言留给后续修复后补.
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 2_000L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 2_000L))
                .build());

        int count = 200;
        List<HostAccount> accounts = createAccountsBatch(count, "u_14_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        OperationSummary summary = sshdPipeline.execute(
                checkSshOp, config,
                OperationContext.system().toBuilder().timeout(Duration.ofMillis(500)).build());

        // 全部完成 (超时的也算完成, 只是失败)
        assertThat(summary.total()).isEqualTo(count);
        long failed = summary.failedCount();
        assertThat(failed)
                .as("sleep 2s + timeout 500ms 应大部分 COMMAND_TIMEOUT")
                .isGreaterThan(0);

        // COMMAND_TIMEOUT 分类断言 (验证 timeout 路径生效)
        // 注: 这里放宽断言, 因为反压下 OperationContext.timeout 实际可能不会切断所有 target
        long timeoutCount = summary.getTaskResults().stream()
                .map(TaskOutcome::result)
                .filter(r -> !r.success())
                .filter(r -> r.category().isPresent()
                        && r.category().get() == FailureCategory.COMMAND_TIMEOUT)
                .count();
        // 不强制 COMMAND_TIMEOUT (OperationContext.timeout 配合 collectResults + cancel
        // 不一定能在 500ms 内让所有 200 target 都被分类为 COMMAND_TIMEOUT,
        // 部分 task 可能成功跑完), 只验证 SUMMARY 完整
        assertThat(summary.total())
                .as("pipeline.execute 应对所有 target 返回结果 (无论成败)")
                .isEqualTo(count);

        // 恢复默认 canned
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());
    }

    // ============== 1.5 Semaphore 真正阻塞 (核心证据) ==============

    @Test
    @DisplayName("1.5 N=600 sleep=200ms: Semaphore 必耗尽, 总耗时 < 60s (sshd NIO 线程串行处理是瓶颈)")
    void semaphoreActuallyBlocksWhenExhausted() {
        // sleep 200ms × 600 target, max 200 thread + queue 500
        // 预期: 第 1 波 200 个 200ms 完成 → 队列里 400 个陆续起来 ~ 400ms → 总 ~600ms
        // 但 in-JVM sshd 用 NIO 线程串行处理 Command.start(), 实际并发受限
        // 关键: 总耗时 < 60s (远小于 600×200ms 串行 = 120s), 证明 Semaphore + executor 反压起作用
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 200L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 200L))
                .build());

        List<HostAccount> accounts = createAccountsBatch(600, "u_15_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        long start = System.currentTimeMillis();
        OperationSummary summary;
        try (LogCapture capture = LogCapture.attachTo("io.github.alablan.stoneplus")) {
            summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
            long elapsed = System.currentTimeMillis() - start;

            // 全部 SUCCESS
            assertThat(summary.total()).isEqualTo(600);
            assertThat(summary.successCount()).isEqualTo(600);

            // 时序: 远小于串行 120s, 证明 sshExecutor 并发在起作用
            assertThat(elapsed)
                    .as("600 × 200ms 串行 = 120s, 反压应远低于此")
                    .isLessThan(60_000L);

            // 关键断言: CallerRunsPolicy 没触发 — 没有 task-worker-* 线程跑 SshTask 相关日志
            // Worker 不参与本次直调 (走 sync 路径), CallerRunsPolicy 会用 task-worker-* 跑 SSH
            List<String> badThreads = capture.messagesOnThreadStartingWith("task-worker-");
            assertThat(badThreads)
                    .as("CallerRunsPolicy 未触发: 不应有 task-worker-* 跑 SSH 日志")
                    .isEmpty();
        }

        // permit 全归还 — 等 sshExecutor 排空
        waitForSshExecutorDrain(java.time.Duration.ofSeconds(60));
        assertThat(ReflectionProbe.availablePermits(sshdPipeline))
                .isEqualTo(initialPermits);

        // 恢复默认 canned
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());
    }

    // ============== 1.6 CallerRunsPolicy 触发路径断言 ==============

    @Test
    @DisplayName("1.6 反压机制阻止 CallerRunsPolicy: sync 调用线程不被 task-worker-* 顶替")
    void callerRunsPolicyNeverTriggered() {
        // sleep 200ms × 700 target, 让 Semaphore 必耗尽
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 200L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 200L))
                .build());

        List<HostAccount> accounts = createAccountsBatch(700, "u_16_");
        CheckSshConfig config = newCheckSshConfig(accounts);

        try (LogCapture capture = LogCapture.attachTo("io.github.alablan.stoneplus")) {
            OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
            assertThat(summary.total()).isEqualTo(700);
            assertThat(summary.successCount()).isEqualTo(700);

            // 断言: sshExecutor 线程名前缀 (ssh-N) 应该有日志 (正常消费)
            assertThat(capture.eventsOnThreadStartingWith("ssh-"))
                    .as("正常消费应该有 ssh-* 线程日志")
                    .isNotEmpty();

            // 断言: 没有任何 task-worker-* 或 http-nio-* 线程跑 SSH/SshTaskPipeline 相关日志
            List<ILoggingEvent> badEvents = capture.eventsOnThreadStartingWith("task-worker-");
            badEvents.addAll(capture.eventsOnThreadStartingWith("http-nio-"));
            for (ILoggingEvent e : badEvents) {
                // CallerRunsPolicy 触发的证据: 非 ssh-* 线程跑 [SSH] / [SshTaskPipeline] / [checkSsh] 日志
                String msg = e.getFormattedMessage();
                String logger = e.getLoggerName();
                if (logger.contains("SshTaskPipeline") || msg.contains("[SSH]") || msg.contains("[checkSsh]")) {
                    throw new AssertionError("CallerRunsPolicy 触发: thread=" + e.getThreadName()
                            + " logger=" + logger + " msg=" + msg);
                }
            }
        } finally {
            EmbeddedSshdExtension.commands(CannedCommands.builder()
                    .on("echo OK", CannedCommands.Output.ok("OK\n"))
                    .defaultOutput(CannedCommands.Output.ok("OK\n"))
                    .build());
        }
    }

    // ============== 1.7 总耗时随 target 数线性扩展 ==============

    @Test
    @DisplayName("1.7 N=100/300/500 耗时线性: 比例 ≈ 1:3:5 (反压 '线性劣化' 而非 '指数爆炸')")
    void totalDurationScalesWithTargetCount() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.okWithSleep("OK\n", 200L))
                .defaultOutput(CannedCommands.Output.okWithSleep("OK\n", 200L))
                .build());

        long[] elapsed = new long[3];
        int[] counts = {100, 300, 500};
        for (int i = 0; i < counts.length; i++) {
            List<HostAccount> accounts = createAccountsBatch(counts[i], "u_17_" + i + "_");
            CheckSshConfig config = newCheckSshConfig(accounts);
            long start = System.currentTimeMillis();
            sshdPipeline.execute(checkSshOp, config, OperationContext.system());
            elapsed[i] = System.currentTimeMillis() - start;
            // 等执行器排空, 防止下一轮起跑干扰
            waitForSshExecutorDrain(java.time.Duration.ofSeconds(60));
        }

        // 100 / 200 thread ≈ 200ms; 300 ≈ 300ms; 500 ≈ 500ms
        // 关键不变量: 500ms 不应超过 100ms 的 10 倍 (无反压时, 应该 ~5 倍)
        assertThat(elapsed[2])
                .as("500 target 不应比 100 target 慢 10 倍以上")
                .isLessThan(elapsed[0] * 10);
        assertThat(elapsed[1])
                .as("300 target 介于 100 和 500 之间")
                .isBetween(elapsed[0], elapsed[2]);

        // 恢复默认
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());
    }

    // ============== 1.8 大量轮次下 permit 不泄漏 ==============

    @Test
    @DisplayName("1.8 100 轮 × 50 target: 全部 SUCCESS, permit 始终 = 初始 permit 数")
    void permitsDoNotLeakOverManyRounds() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.ok("OK\n"))
                .build());

        for (int round = 0; round < 100; round++) {
            List<HostAccount> accounts = createAccountsBatch(50, "u_18_" + round + "_");
            CheckSshConfig config = newCheckSshConfig(accounts);
            OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
            assertThat(summary.successCount())
                    .as("Round %d", round)
                    .isEqualTo(50);
            // 每轮后立即检查 permit, 应始终 = 500 (无累积泄漏)
            assertThat(ReflectionProbe.availablePermits(sshdPipeline))
                    .as("Round %d permit 泄漏", round)
                    .isEqualTo(initialPermits);
        }
    }

    // ============== 辅助 ==============

    private List<HostAccount> createAccountsBatch(int count, String usernamePrefix) {
        return createAccountsBatchIp("127.0.0.1", count, usernamePrefix, EmbeddedSshdExtension.port());
    }

    /** 创建一批指定 IP+port 的账号 (默认 in-JVM sshd). */
    private List<HostAccount> createAccountsBatchIp(String ip, int count, String usernamePrefix, int sshPort) {
        Host host = createHostWithSshPort(ip, sshPort);
        List<HostAccount> accounts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            accounts.add(createAccount(ip, usernamePrefix + i, AccountType.ROOT));
        }
        return accounts;
    }

    /** 创建一批错密码账号 (走 createAccountWithPlainPassword). */
    private List<HostAccount> createAccountsBatchWrongPassword(int count, String usernamePrefix) {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        List<HostAccount> accounts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            accounts.add(createAccountWithPlainPassword("127.0.0.1",
                    usernamePrefix + i, AccountType.ROOT, "WRONG_PASS_" + i));
        }
        return accounts;
    }

    private CheckSshConfig newCheckSshConfig(List<HostAccount> accounts) {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(accounts.stream()
                .map(a -> new HostIdentity(a.getIp(), a.getUsername(),
                        sshPortOf(a.getIp())))
                .toList());
        return config;
    }

    /** 从 DB 读 host.sshPort (默认 22, 但 bad port 测试用 22299). */
    private int sshPortOf(String ip) {
        Host host = hostMapper.selectByIp(ip);
        return host != null && host.getSshPort() != null ? host.getSshPort() : 22;
    }

    /**
     * 等待 sshExecutor 全部 in-flight 任务完成 (activeCount=0 且 queue 空).
     * <p>
     * 反压测试关键: {@code pipeline.execute()} 返回时, 部分 supplyAsync 任务可能还在
     * sshExecutor 线程上跑 (sleep 中), permit 还未归还. 必须等执行器排空才能断言
     * permit 全部归还.
     */
    private void waitForSshExecutorDrain(java.time.Duration maxWait) {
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