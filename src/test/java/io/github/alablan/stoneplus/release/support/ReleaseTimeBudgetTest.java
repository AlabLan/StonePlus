package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * §6.4 动态超时公式形状锁定 (逐字): max(floor, 分段和) / 速度退化 / lanes×1.5.
 * 速度假设是链路质量下限 — 速度配置为 0/负数时动态段退化 0, 只剩 floor (不炸执行链).
 *
 * @author Yanglf
 */
class ReleaseTimeBudgetTest {

    private final StonePlusProperties.Release cfg = new StonePlusProperties.Release();
    private final StonePlusProperties.Process proc = new StonePlusProperties.Process();

    @Test
    void 小制品走floor_行为与固定超时一致() {
        // 1MB @ 500KB/s ≈ 2s 传输 + 10ms hash — 远小于 rowTimeout(30min) floor
        Duration budget = ReleaseTimeBudget.rowBudget(cfg, proc, 1024L * 1024);
        assertThat(budget).isEqualTo(cfg.getRowTimeout());
    }

    @Test
    void 大制品动态和生效_各段按公式累加() {
        // 2GB: transfer = 2GB/500KB/s ≈ 4166s; hash = 2GB/100MB/s = 20s (超 probeTimeout 5s floor)
        long size = 2L * 1024 * 1024 * 1024;
        long transferMs = size / cfg.getMinTransferSpeed() * 1000L;
        long hashMs = size / cfg.getHashReadSpeed() * 1000L;
        long stopMs = (proc.getStopGraceSec() + proc.getKillWaitSec()
                + proc.getStopReviveWatchSeconds()) * 1000L;
        long startMs = proc.getMatchWindow().toMillis() + 2 * proc.getExecStartTimeout().toMillis();
        long verifyMs = (long) cfg.getVerifyProbeCount()
                * (proc.getProbeTimeout().toMillis() + proc.getMatchPollInterval().toMillis());
        Duration budget = ReleaseTimeBudget.rowBudget(cfg, proc, size);
        assertThat(budget.toMillis()).isEqualTo(transferMs + hashMs + stopMs + startMs + verifyMs);
        assertThat(budget).isGreaterThan(cfg.getRowTimeout());
    }

    @Test
    void 停止观察窗单级覆盖_预算按覆盖值计价_null回退全局() {
        // 2GB 大包让动态段生效 (绕开 rowTimeout floor), 单独观察窗放大 20s → 100s
        long size = 2L * 1024 * 1024 * 1024;
        long base = ReleaseTimeBudget.rowBudget(cfg, proc, size).toMillis();
        long withOverride = ReleaseTimeBudget.rowBudget(cfg, proc, size, 100).toMillis();
        assertThat(withOverride - base).isEqualTo(80_000L);  // (100-20)s 观察窗差
        // NULL 显式传入 = 回退全局, 与 3 参重载一致
        assertThat(ReleaseTimeBudget.rowBudget(cfg, proc, size, null).toMillis()).isEqualTo(base);
        // 0 (单轮裁决) 合法: 预算缩短 20s
        assertThat(ReleaseTimeBudget.rowBudget(cfg, proc, size, 0).toMillis()).isEqualTo(base - 20_000L);
    }

    @Test
    void taskBudget_单级观察窗覆盖透传每行() {
        cfg.setTaskTimeout(Duration.ofSeconds(30));
        List<Long> sizes = List.of(2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024);
        long base = ReleaseTimeBudget.taskBudget(cfg, proc, sizes).toMillis();
        long withOverride = ReleaseTimeBudget.taskBudget(cfg, proc, sizes, 60).toMillis();
        // 2 行各 +40s, lanes=2 → Σ/lanes 增 40s, ×1.5 = +60s
        assertThat(withOverride - base).isEqualTo(60_000L);
        assertThat(ReleaseTimeBudget.taskBudget(cfg, proc, sizes, null).toMillis()).isEqualTo(base);
    }

    @Test
    void hashBudget_floor与速度退化() {
        // 小文件: max(probeTimeout, 动态) = probeTimeout
        assertThat(ReleaseTimeBudget.hashBudget(cfg, proc, 1024L))
                .isEqualTo(proc.getProbeTimeout());
        // 2GB @ 100MB/s = 20s > 5s floor → 动态值
        long size = 2L * 1024 * 1024 * 1024;
        assertThat(ReleaseTimeBudget.hashBudget(cfg, proc, size).toMillis())
                .isEqualTo(size / cfg.getHashReadSpeed() * 1000L);
        // 非法速度配置退化为 floor
        cfg.setHashReadSpeed(0);
        assertThat(ReleaseTimeBudget.hashBudget(cfg, proc, size)).isEqualTo(proc.getProbeTimeout());
        cfg.setHashReadSpeed(100L * 1024 * 1024);
    }

    @Test
    void taskBudget_行在排队只吃任务级deadline_形状为x1点5() {
        // floor 缩小到秒级 → 动态形状可精确锁定: 3 行, lanes=3; Σ 行预算/3 × 1.5
        cfg.setTaskTimeout(Duration.ofSeconds(30));
        List<Long> sizes = List.of(2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024);
        long sumRows = sizes.stream().mapToLong(s ->
                ReleaseTimeBudget.rowBudget(cfg, proc, s).toMillis()).sum();
        Duration budget = ReleaseTimeBudget.taskBudget(cfg, proc, sizes);
        assertThat(budget.toMillis()).isEqualTo((long) (sumRows / 3 * 1.5));
        assertThat(budget).isGreaterThan(cfg.getTaskTimeout());
    }

    @Test
    void taskBudget_行数超线程数时_lanes封顶为threadPoolSize() {
        // 12 行, threadPoolSize=5 → lanes=5 (对齐 TASK_SAFETY_FACTOR 公式的分母封顶);
        // 显式设 5 锁住此形状测试, 不受全局默认值 (2026-11-26 起 10) 调整影响;
        // floor 缩小到秒级 → 动态形状可精确锁定
        cfg.setTaskTimeout(Duration.ofSeconds(30));
        cfg.setThreadPoolSize(5);
        List<Long> sizes = List.of(2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024,
                2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024,
                2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024,
                2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024);
        long sumRows = sizes.stream().mapToLong(s ->
                ReleaseTimeBudget.rowBudget(cfg, proc, s).toMillis()).sum();
        Duration budget = ReleaseTimeBudget.taskBudget(cfg, proc, sizes);
        assertThat(budget.toMillis()).isEqualTo((long) (sumRows / 5 * 1.5));
    }

    @Test
    void taskBudget_行少或空时_floor兜底_lanes至少1() {
        assertThat(ReleaseTimeBudget.taskBudget(cfg, proc, List.of()))
                .isEqualTo(cfg.getTaskTimeout());
        // 1 行小制品 → dynamic = rowBudget × 1.5 < 6h floor → floor
        assertThat(ReleaseTimeBudget.taskBudget(cfg, proc, List.of(1024L * 1024)))
                .isEqualTo(cfg.getTaskTimeout());
        // null 尺寸 (v2 重启行无传输段) → 行按去传输分段和计价, 不 NPE (Arrays.asList 容 null)
        assertThat(ReleaseTimeBudget.taskBudget(cfg, proc, java.util.Arrays.asList((Long) null)))
                .isEqualTo(cfg.getTaskTimeout());
    }
}
