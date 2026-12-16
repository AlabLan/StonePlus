package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;

import java.time.Duration;
import java.util.List;

/**
 * 发版动态超时预算 (SPEC_RELEASE_ROLLBACK §6.4, 纯函数 + 单测锁公式) —
 * 全部 {@code max(基本值, 动态值)} 语义, 基本值即配置 floor, 小制品/快链路行为与
 * 固定超时时代完全一致.
 * <p>
 * 公式 (§6.4 逐字):
 * <pre>
 * rowBudget    = max(rowTimeout, hashBudget + transferBudget + stopBudget + startBudget + verifyBudget)
 * taskBudget   = max(taskTimeout, Σ行预算 / lanes × 1.5)      // lanes = min(threadPoolSize, 行数)
 * hashBudget   = max(probeTimeout, size / hashReadSpeed)
 * transferBudget = size / minTransferSpeed
 * stopBudget   = stopGraceSec + killWaitSec + reviveWatchSeconds  // 优雅等死 + KILL 等死 + 拉起观察窗
 * startBudget  = matchWindow + 2 × execStartTimeout         // 预匹配 + exec + 观察轮询
 * verifyBudget = probeCount × (probeTimeout + matchPollInterval)
 * </pre>
 * 速度假设 (500KB/s 传输 / 100MB/s sha256) 是<b>链路质量下限</b>, 不是实测值:
 * 实际速度低于假设的行会在 deadline 处按超时失败, 这是预期行为.
 * <p>
 * 任务级 ×1.5 吸收多任务竞争全局信号量与批间闸门等待波动, 纯兜底语义 (对齐
 * file-dist TASK_SAFETY_FACTOR); 行在信号量排队不消耗行级超时但消耗任务级 deadline.
 * <p>
 * 停止/启动窗口取 {@code stone-plus.process.*} 既有值 — 发版域不新增窗口键 (§9.4);
 * 发布单可显式覆盖停止观察窗 (stop_observe_seconds, 空=跟随配置), 覆盖版重载
 * 由执行器/协调者按单级值计价.
 *
 * @author Yanglf
 */
public final class ReleaseTimeBudget {

    /** 任务级兜底安全系数 — 吸收多任务竞争全局信号量 + 排队/闸门时间波动 */
    private static final double TASK_SAFETY_FACTOR = 1.5;

    private ReleaseTimeBudget() {
    }

    /**
     * 行级生效预算 = max(rowTimeout, hash + transfer + stop + start + verify 分段和).
     * size 为 null/未知 (影子制品/回滚行无传输) 时传输与哈希段按 0 计 — 剩余段
     * (停止/启动/验证) 仍参与动态和, floor 兜底.
     */
    public static Duration rowBudget(StonePlusProperties.Release cfg, StonePlusProperties.Process proc,
                                     Long artifactSizeBytes) {
        return rowBudget(cfg, proc, artifactSizeBytes, null);
    }

    /**
     * 行级预算 (发布单级停止拉起观察窗覆盖版): {@code reviveWatchSecondsOverride}
     * 非空时停止段按单级值计价 (0=单轮 / 1-120), 否则取
     * {@code proc.stop-revive-watch-seconds}. 覆盖值与执行器 STOP 步传入的
     * 观察窗同源 — 防止单级放大观察窗后撞任务级 deadline.
     */
    public static Duration rowBudget(StonePlusProperties.Release cfg, StonePlusProperties.Process proc,
                                     Long artifactSizeBytes, Integer reviveWatchSecondsOverride) {
        Duration floor = cfg.getRowTimeout();
        long hashMs = artifactSizeBytes == null || artifactSizeBytes <= 0
                ? 0 : hashBudget(cfg, proc, artifactSizeBytes).toMillis();
        long transferMs = artifactSizeBytes == null || artifactSizeBytes <= 0
                ? 0 : transferMs(artifactSizeBytes, cfg.getMinTransferSpeed());
        long observeSec = reviveWatchSecondsOverride != null
                ? reviveWatchSecondsOverride : proc.getStopReviveWatchSeconds();
        long stopMs = (long) proc.getStopGraceSec() * 1000L
                + (long) proc.getKillWaitSec() * 1000L + (long) observeSec * 1000L;
        long startMs = proc.getMatchWindow().toMillis() + 2 * proc.getExecStartTimeout().toMillis();
        long verifyMs = (long) cfg.getVerifyProbeCount() * (proc.getProbeTimeout().toMillis()
                + proc.getMatchPollInterval().toMillis());
        long dynamicMs = hashMs + transferMs + stopMs + startMs + verifyMs;
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    /**
     * sha256sum 生效预算 = max(probeTimeout, size / hashReadSpeed).
     * 小文件维持探测节奏; 大制品 (2GB @ 100MB/s ≈ 20s) 自动放宽 —
     * 固定 5s probeTimeout 在大制品下必炸 (size ≤ 0 时退化为 probeTimeout).
     */
    public static Duration hashBudget(StonePlusProperties.Release cfg, StonePlusProperties.Process proc,
                                      long sizeBytes) {
        Duration floor = proc.getProbeTimeout();
        if (sizeBytes <= 0) {
            return floor;
        }
        long dynamicMs = transferMs(sizeBytes, cfg.getHashReadSpeed());
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    /**
     * 任务级生效预算 = max(taskTimeout, Σ 各行实际生效预算 / lanes × 1.5).
     * lanes = min(threadPoolSize, 可执行行数) 且至少 1.
     *
     * @param rowSizes 可执行行的制品大小集合 (null 元素 = 影子/无尺寸, 按分段和去传输计价)
     */
    public static Duration taskBudget(StonePlusProperties.Release cfg, StonePlusProperties.Process proc,
                                      List<Long> rowSizes) {
        return taskBudget(cfg, proc, rowSizes, null);
    }

    /** 任务级预算 (发布单级停止拉起观察窗覆盖版), 覆盖值透传每行 rowBudget. */
    public static Duration taskBudget(StonePlusProperties.Release cfg, StonePlusProperties.Process proc,
                                      List<Long> rowSizes, Integer reviveWatchSecondsOverride) {
        Duration floor = cfg.getTaskTimeout();
        int lanes = Math.max(1, Math.min(cfg.getThreadPoolSize(), rowSizes.size()));
        long totalMs = 0;
        for (Long size : rowSizes) {
            totalMs += rowBudget(cfg, proc, size, reviveWatchSecondsOverride).toMillis();
        }
        long dynamicMs = (long) (totalMs / lanes * TASK_SAFETY_FACTOR);
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    private static long transferMs(long sizeBytes, long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            // 速度假设配置为非法值时退化为不计动态部分 (只剩其余段/基本值), 不抛异常炸执行链
            return 0;
        }
        return sizeBytes / bytesPerSecond * 1000L;
    }

    private static Duration maxDuration(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
