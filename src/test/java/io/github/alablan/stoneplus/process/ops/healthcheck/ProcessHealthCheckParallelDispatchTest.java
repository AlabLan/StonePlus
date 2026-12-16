package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 探活并行写库 (2026-11-19) 单元测试.
 * <p>
 * 锁定三条契约:
 * <ol>
 *     <li>dispatch 并行提交全部 outcome, 且 join 等待所有写库完成才返回</li>
 *     <li>单条写库异常被隔离 (onSuccess 内部 catch), 不影响其他 outcome 落库</li>
 *     <li>非 ALIVE 状态 (REBIND/FAILED) 分派语义不变, SSH 失败 (onFailure) 不落库</li>
 * </ol>
 * 另验证 {@link ResultHandler#dispatch} 默认实现的逐条兜底语义 (其他 op 零改动).
 */
class ProcessHealthCheckParallelDispatchTest {

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "root", 22);

    private ThreadPoolTaskExecutor executor;
    private IProcessManagedService service;
    private ProcessHealthCheckResultHandler handler;

    @BeforeEach
    void setUp() {
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("test-result-dispatch-");
        executor.initialize();
        service = mock(IProcessManagedService.class);
        handler = new ProcessHealthCheckResultHandler(service, executor);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void dispatch_parallelsAllOutcomes_andJoinsBeforeReturn() throws Exception {
        int n = 20;
        int poolThreads = 4;
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        CountDownLatch poolSaturated = new CountDownLatch(poolThreads);
        CountDownLatch release = new CountDownLatch(1);

        // 每条写库进来先阻塞在 release 上, 模拟慢 DB 写.
        // 池有 poolThreads 条线程, 若真并行, 应有 poolThreads 条同时进入 (池饱和);
        // 若串行, 同一时刻只有 1 条进入, poolSaturated 永远等不满.
        doAnswer(inv -> {
            int cur = inFlight.incrementAndGet();
            peak.accumulateAndGet(cur, Math::max);
            poolSaturated.countDown();
            release.await(5, TimeUnit.SECONDS);
            inFlight.decrementAndGet();
            return null;
        }).when(service).applyHealthCheckAlive(anyString(), any(), anyString());

        List<TaskOutcome> outcomes = aliveOutcomes(n);
        Thread dispatchThread = new Thread(() -> handler.dispatch(outcomes, config()));
        dispatchThread.start();

        // 池被打满 = 至少 poolThreads 条并行在写 — 证明真并行而非串行
        assertThat(poolSaturated.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(peak.get()).as("写库并发峰值").isGreaterThan(1);

        // 放行后 dispatch 线程必须等全部 n 条完成才返回 (join 语义)
        release.countDown();
        dispatchThread.join(5_000);
        assertThat(dispatchThread.isAlive()).as("dispatch 应已 join 全部完成").isFalse();

        verify(service, times(n)).applyHealthCheckAlive(anyString(), any(), anyString());
    }

    @Test
    void dispatch_isolatesOneFailure_fromOtherOutcomes() {
        doAnswer(inv -> {
            if ("process-2".equals(inv.getArgument(0))) {
                throw new RuntimeException("模拟单条写库失败");
            }
            return null;
        }).when(service).applyHealthCheckAlive(anyString(), any(), anyString());

        handler.dispatch(aliveOutcomes(5), config());

        // 失败的那条被 onSuccess 内部 catch, 其余 4 条照常写入
        verify(service, times(5)).applyHealthCheckAlive(anyString(), any(), anyString());
    }

    @Test
    void dispatch_preservesStatusRouting() {
        List<TaskOutcome> outcomes = new ArrayList<>();
        outcomes.add(alive("process-alive"));
        outcomes.add(rebind("process-rebind"));
        outcomes.add(failed("process-failed"));

        handler.dispatch(outcomes, config());

        verify(service).applyHealthCheckAlive(eq("process-alive"), any(), anyString());
        verify(service).applyHealthCheckRebind(eq("process-rebind"), any(), any(), anyString());
        verify(service).applyHealthCheckFailed(eq("process-failed"), eq(0),
                eq(LastChangeCode.PROCESS_DIED), anyString());
    }

    @Test
    void dispatch_sshFailure_doesNotWriteBusinessState() {
        TaskResult fail = TaskResult.fail(IDENTITY, "连接超时", FailureCategory.CONNECT_TIMEOUT, "process-fail");
        handler.dispatch(List.of(outcome(fail)), config());

        // 探活异常不落业务态 — 并行分发不改变 onFailure 语义
        verify(service, never()).applyHealthCheckAlive(anyString(), any(), anyString());
        verify(service, never()).applyHealthCheckFailed(anyString(), org.mockito.ArgumentMatchers.anyInt(),
                any(), anyString());
    }

    @Test
    void defaultDispatch_fallsBackToPerOutcome_onSuccessOnFailure() {
        // ResultHandler 默认 dispatch 逐条调 onSuccess/onFailure — 其他 op 零改动语义
        AtomicInteger success = new AtomicInteger();
        AtomicInteger failure = new AtomicInteger();
        ResultHandler<ProcessHealthCheckConfig> recorder = new ResultHandler<>() {
            @Override
            public void onSuccess(TaskOutcome o, ProcessHealthCheckConfig c) {
                success.incrementAndGet();
            }

            @Override
            public void onFailure(TaskOutcome o, ProcessHealthCheckConfig c) {
                failure.incrementAndGet();
            }
        };
        List<TaskOutcome> outcomes = List.of(alive("p1"), outcome(
                TaskResult.fail(IDENTITY, "x", FailureCategory.UNKNOWN, "p2")));
        recorder.dispatch(outcomes, config());

        assertThat(success.get()).isEqualTo(1);
        assertThat(failure.get()).isEqualTo(1);
    }

    // ============== helper ==============

    private static List<TaskOutcome> aliveOutcomes(int n) {
        List<TaskOutcome> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(alive("process-" + i));
        }
        return list;
    }

    private static TaskOutcome alive(String processId) {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "ALIVE");
        data.put("message", "探活正常");
        return outcome(TaskResult.success(IDENTITY, data, processId));
    }

    private static TaskOutcome rebind(String processId) {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "REBIND");
        data.put("winner", new ProcessCandidate(12345, 0, "root", "/app", "/app", "10:00", "00:01", "java -jar app"));
        return outcome(TaskResult.success(IDENTITY, data, processId));
    }

    private static TaskOutcome failed(String processId) {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "FAILED");
        data.put("matchCount", 0);
        return outcome(TaskResult.success(IDENTITY, data, processId));
    }

    private static TaskOutcome outcome(TaskResult result) {
        return new TaskOutcome(result, Instant.now().minusMillis(100), Instant.now());
    }

    private static ProcessHealthCheckConfig config() {
        return new ProcessHealthCheckConfig();
    }
}
