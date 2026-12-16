package io.github.alablan.stoneplus.distribution.dto;

import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;

import java.time.Instant;

/**
 * 文件分发任务 VO (列表页 + 详情页共用).
 *
 * @author Yanglf
 */
public record FileDistTaskVO(
        String id,
        FileDistTaskStatus status,
        String uploadFileName,
        /** 用户可读任务名称 (选填; NULL 回退展示 uploadFileName) */
        String taskName,
        String operator,
        Integer rowCount,
        Integer validCount,
        Integer invalidCount,
        FileDistPreflightStatus preflightStatus,
        Instant preflightAt,
        Integer successCount,
        Integer failedCount,
        Integer skippedCount,
        Integer cancelledCount,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        Instant createTime
) {
}
