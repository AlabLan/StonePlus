package io.github.alablan.stoneplus.restart.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;

import java.time.Instant;

/**
 * 重启单行 VO (列表页 + 详情页共用, SPEC_RESTART §5) — 镜像 {@code ReleaseTaskVO}
 * (去 artifact/kind/回滚链/currentPhase/resolveStatus/分段计数).
 * <p>
 * 可空面: 服务集被删、名字选填、起止与耗时未开始前缺席.
 *
 * @author Yanglf
 */
public record RestartTaskVO(
        String id,
        String serviceId,
        String serviceName,
        String name,
        ReleaseScopeType scopeType,
        String scopeJson,
        Integer batchCount,
        Integer verifyProbeCount,
        Integer rollingIntervalSeconds,
        ReleaseStopMode stopMode,
        Integer stopObserveSeconds,
        RestartTaskStatus status,
        Integer totalCount,
        Integer successCount,
        Integer failedCount,
        Integer skippedCount,
        Integer cancelledCount,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        String operator,
        Instant createTime
) {
}
