package io.github.alablan.stoneplus.distribution.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;

import java.time.Duration;
import java.util.List;

/**
 * 文件分发动态超时预算 — 全部 {@code max(基本值, 动态值)} 语义, 基本值即历史固定值,
 * 小文件行为与固定超时时代完全一致 (2026-10-21 方案定稿).
 * <p>
 * 速度假设 (500KB/s 传输 / 20MB/s 打包 / 50MB/s md5 读盘) 是<b>链路质量下限</b>,
 * 不是实测值: 实际速度低于假设的行会在 deadline 处按超时失败, 这是预期行为.
 * <p>
 * 任务级公式: {@code Σ 各行实际生效预算 / 有效并行度 × 1.5} — 行在信号量排队
 * 不消耗行级超时但消耗任务级 deadline, 所以任务 cap 必须按 "总工作量 ÷ 并行度"
 * 的形状算; ×1.5 吸收多任务竞争全局信号量与排队波动, 纯兜底语义.
 *
 * @author Yanglf
 */
public final class FileDistTimeBudget {

    /** 任务级兜底安全系数 — 吸收多任务竞争全局信号量 + 排队时间波动 */
    private static final double TASK_SAFETY_FACTOR = 1.5;

    private FileDistTimeBudget() {
    }

    /**
     * 行级生效预算 = max(rowTimeout, rowOverheadBase + size / minTransferSpeed).
     * size 为 null/未知 (du 失败未落库) 时退化为基本值.
     */
    public static Duration rowBudget(StonePlusProperties.FileDist cfg, Long srcFileSizeBytes) {
        Duration floor = cfg.getRowTimeout();
        if (srcFileSizeBytes == null || srcFileSizeBytes <= 0) {
            return floor;
        }
        long dynamicMs = cfg.getRowOverheadBase().toMillis()
                + transferMs(srcFileSizeBytes, cfg.getMinTransferSpeed());
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    /**
     * 打包生效预算 = max(packTimeout, du 估算 / packMinSpeed).
     * du 失败 (-1/0) 时退化为基本值 — 尺寸未知无法为打包计价, 基本值兜底.
     */
    public static Duration packBudget(StonePlusProperties.FileDist cfg, long duEstimateBytes) {
        Duration floor = cfg.getPackTimeout();
        if (duEstimateBytes <= 0) {
            return floor;
        }
        long dynamicMs = transferMs(duEstimateBytes, cfg.getPackMinSpeed());
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    /**
     * md5sum 生效预算 = max(probeTimeout, size / md5ReadSpeed).
     * 小文件维持 10s 探测节奏; 大文件 (20GB @ 50MB/s ≈ 7min) 自动放宽 —
     * 修复 3GB 时代 md5 复用 probeTimeout 已临界的问题.
     */
    public static Duration md5Budget(StonePlusProperties properties, long sizeBytes) {
        Duration floor = properties.getFile().getProbeTimeout();
        if (sizeBytes <= 0) {
            return floor;
        }
        long dynamicMs = transferMs(sizeBytes, properties.getFileDist().getMd5ReadSpeed());
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    /**
     * 任务级生效预算 = max(taskTimeout, Σ 各行实际生效预算 / lanes × 1.5).
     * lanes = min(threadPoolSize, 可执行行数) 且至少 1.
     *
     * @param rowSizes 可执行行的源大小集合 (null 元素 = 尺寸未知, 按 floor 计价)
     */
    public static Duration taskBudget(StonePlusProperties.FileDist cfg, List<Long> rowSizes) {
        Duration floor = cfg.getTaskTimeout();
        int lanes = Math.max(1, Math.min(cfg.getThreadPoolSize(), rowSizes.size()));
        long totalMs = 0;
        for (Long size : rowSizes) {
            totalMs += rowBudget(cfg, size).toMillis();
        }
        long dynamicMs = (long) (totalMs / lanes * TASK_SAFETY_FACTOR);
        return maxDuration(floor, Duration.ofMillis(dynamicMs));
    }

    private static long transferMs(long sizeBytes, long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            // 速度假设配置为非法值时退化为不计动态部分 (只剩基底/基本值), 不抛异常炸执行链
            return 0;
        }
        return sizeBytes / bytesPerSecond * 1000L;
    }

    private static Duration maxDuration(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
