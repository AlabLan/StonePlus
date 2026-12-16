package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseBatchMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 发布单终态判定 (SPEC §6.1, 原样照搬 file-dist deriveFinalStatus 镜像断言)
 * + rolled_back_by 回填 hook (BA4, I5 只写一次).
 *
 * @author Yanglf
 */
class ReleaseExecuteServiceTest {

    @Test
    void 取消优先_哪怕部分行已成功() {
        assertThat(ReleaseExecuteService.deriveFinalStatus(true, 5, 0, 0))
                .isEqualTo(ReleaseTaskStatus.CANCELLED);
        assertThat(ReleaseExecuteService.deriveFinalStatus(true, 0, 3, 2))
                .isEqualTo(ReleaseTaskStatus.CANCELLED);
    }

    @Test
    void failed为0即SUCCESS_含全跳过() {
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 10, 0, 0))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 0, 0, 10))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 3, 0, 7))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
    }

    @Test
    void 全失败且无成功无跳过_FAILED() {
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 0, 10, 0))
                .isEqualTo(ReleaseTaskStatus.FAILED);
    }

    @Test
    void 混合结果_PARTIAL() {
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 7, 2, 1))
                .isEqualTo(ReleaseTaskStatus.PARTIAL);
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 0, 1, 9))
                .isEqualTo(ReleaseTaskStatus.PARTIAL);
        assertThat(ReleaseExecuteService.deriveFinalStatus(false, 0, 2, 0))
                .isEqualTo(ReleaseTaskStatus.FAILED);
    }

    // ---- rolled_back_by 回填 hook (§6.1: 终态单被回滚单成功回滚 → 徽标, 只写一次) ----

    @Test
    void 回滚单SUCCESS_回填源单rolled_back_by() {
        ReleaseTaskMapper taskMapper = Mockito.mock(ReleaseTaskMapper.class);
        ReleaseTask rollback = new ReleaseTask();
        rollback.setId("rb1");
        rollback.setKind(ReleaseTaskKind.ROLLBACK);
        rollback.setSourceReleaseId("src1");
        when(taskMapper.selectById("rb1")).thenReturn(rollback);

        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "rb1", ReleaseTaskStatus.SUCCESS);

        verify(taskMapper).backfillRolledBackBy("src1", "rb1");
    }

    @Test
    void 非SUCCESS终态_不回填_源单不算被回滚() {
        ReleaseTaskMapper taskMapper = Mockito.mock(ReleaseTaskMapper.class);
        ReleaseTask rollback = new ReleaseTask();
        rollback.setId("rb1");
        rollback.setKind(ReleaseTaskKind.ROLLBACK);
        rollback.setSourceReleaseId("src1");
        when(taskMapper.selectById("rb1")).thenReturn(rollback);

        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "rb1", ReleaseTaskStatus.PARTIAL);
        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "rb1", ReleaseTaskStatus.FAILED);
        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "rb1", ReleaseTaskStatus.CANCELLED);

        verify(taskMapper, never()).backfillRolledBackBy(anyString(), anyString());
    }

    @Test
    void 正向单SUCCESS_不回填_零额外写() {
        ReleaseTaskMapper taskMapper = Mockito.mock(ReleaseTaskMapper.class);
        ReleaseTask deploy = new ReleaseTask();
        deploy.setId("dep1");
        deploy.setKind(ReleaseTaskKind.DEPLOY);
        when(taskMapper.selectById("dep1")).thenReturn(deploy);

        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "dep1", ReleaseTaskStatus.SUCCESS);

        verify(taskMapper, never()).backfillRolledBackBy(anyString(), anyString());
    }

    @Test
    void 回滚单无源单引用_不回填() {
        ReleaseTaskMapper taskMapper = Mockito.mock(ReleaseTaskMapper.class);
        ReleaseTask rollback = new ReleaseTask();
        rollback.setId("rb1");
        rollback.setKind(ReleaseTaskKind.ROLLBACK);
        when(taskMapper.selectById("rb1")).thenReturn(rollback);

        ReleaseExecuteService.backfillRolledBackByIfNeeded(taskMapper, "rb1", ReleaseTaskStatus.SUCCESS);

        verify(taskMapper, never()).backfillRolledBackBy(anyString(), anyString());
    }

    // ---- 提交被拒时的许可归还 (防御性回归: 配置漂移导致池满时不能泄漏许可) ----

    private static final int LANES = 3;

    private ReleaseExecuteService newService(ThreadPoolTaskExecutor pool) {
        StonePlusProperties props = new StonePlusProperties();
        props.getRelease().setThreadPoolSize(LANES);
        return new ReleaseExecuteService(
                Mockito.mock(ReleaseTaskMapper.class), Mockito.mock(ReleaseBatchMapper.class),
                Mockito.mock(ReleaseItemMapper.class), Mockito.mock(ReleaseArtifactMapper.class),
                Mockito.mock(DistributionRowExecutor.class), Mockito.mock(RestartRowExecutor.class),
                props, pool, Mockito.mock(ThreadPoolTaskExecutor.class),
                Mockito.mock(ThreadPoolTaskExecutor.class));
    }

    private static ReleaseItem row(String hostId) {
        ReleaseItem row = new ReleaseItem();
        row.setRowNum(1);
        row.setHostId(hostId);
        row.setId("item-1");
        return row;
    }

    @Test
    void 提交被拒时_全局与主机许可均归还_容量不泄漏() throws InterruptedException {
        // execute 直接抛拒绝 — 模拟池/队列满 (当前默认配置下不可达, 锁定配置漂移后的安全性)
        ThreadPoolTaskExecutor rejecting = new ThreadPoolTaskExecutor() {
            @Override
            public void execute(Runnable task) {
                throw new RejectedExecutionException("pool full (test)");
            }
        };
        ReleaseExecuteService svc = newService(rejecting);
        ReleaseRunContext ctx = new ReleaseRunContext("r1", Instant.now().plusSeconds(60), 2);
        ReleaseItem row = row("host-1");

        // 走真实准入路径: 先主机后全局, 两个许可都 -1 (数字断言, 布尔盖不住超发)
        svc.acquirePermits(row, ctx);
        assertThat(svc.globalAvailablePermits()).as("acquire 后全局许可 -1").isEqualTo(LANES - 1);
        assertThat(ctx.hostPermits.get("host-1").availablePermits()).as("acquire 后主机许可 -1").isEqualTo(1);

        assertThatThrownBy(() -> svc.submitRow(() -> {
        }, row, ctx, "分发"))
                .isInstanceOf(RejectedExecutionException.class);

        assertThat(svc.globalAvailablePermits()).as("提交被拒后全局许可必须归还(不能超发)")
                .isEqualTo(LANES);
        assertThat(ctx.hostPermits.get("host-1").availablePermits())
                .as("提交被拒后主机许可必须归还").isEqualTo(2);
        assertThat(ctx.inflight).as("被拒任务不进在途表").isEmpty();
    }

    @Test
    void 正常提交时_许可在任务完成后归还() throws InterruptedException {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.initialize();
        ReleaseExecuteService svc = newService(pool);
        ReleaseRunContext ctx = new ReleaseRunContext("r2", Instant.now().plusSeconds(60), 2);
        ReleaseItem row = row("host-2");
        svc.acquirePermits(row, ctx);
        assertThat(svc.globalAvailablePermits()).isEqualTo(LANES - 1);

        CompletableFuture<Void> f = svc.submitRow(() -> {
        }, row, ctx, "分发");
        f.join();

        assertThat(svc.globalAvailablePermits()).as("任务完成后全局许可归还(不能超发)").isEqualTo(LANES);
        assertThat(ctx.hostPermits.get("host-2").availablePermits()).isEqualTo(2);
        pool.shutdown();
    }

    @Test
    void 取消future时_许可必须等任务真正退出才归还() throws Exception {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.initialize();
        ReleaseExecuteService svc = newService(pool);
        ReleaseRunContext ctx = new ReleaseRunContext("r3", Instant.now().plusSeconds(60), 2);
        ReleaseItem row = row("host-3");
        svc.acquirePermits(row, ctx);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch taskExited = new CountDownLatch(1);
        CompletableFuture<Void> f = svc.submitRow(() -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                taskExited.countDown();
            }
        }, row, ctx, "重启");
        assertThat(started.await(5, TimeUnit.SECONDS)).as("行任务应已启动").isTrue();

        // cancel(future) 只完成 future, 不中断已跑的 runnable (JDK cancel(true) 语义)
        f.cancel(true);
        assertThat(f.isCancelled()).as("future 应立即取消").isTrue();
        assertThat(svc.globalAvailablePermits())
                .as("任务仍在 SSH 中, 全局许可绝不能因 cancel 提前归还").isEqualTo(LANES - 1);
        assertThat(ctx.hostPermits.get("host-3").availablePermits())
                .as("任务仍在 SSH 中, 主机许可绝不能因 cancel 提前归还").isEqualTo(1);

        // 任务真正退出 → runnable 的 finally 归还 (等任务信号, 不能等 future 完成 — 后者已被 cancel 立即完成)
        release.countDown();
        assertThat(taskExited.await(5, TimeUnit.SECONDS)).as("行任务应已退出").isTrue();
        // taskExited 触发在 task.run() 的 finally, releasePermits 在其外层的 finally — 短暂轮询等归位
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (svc.globalAvailablePermits() != LANES && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(svc.globalAvailablePermits()).as("任务退出后全局许可归还").isEqualTo(LANES);
        assertThat(ctx.hostPermits.get("host-3").availablePermits()).isEqualTo(2);
        pool.shutdown();
    }
}
