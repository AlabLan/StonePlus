package io.github.alablan.stoneplus.restart.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.restart.enums.RestartItemStage;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;

import java.time.Instant;
import java.util.List;

/**
 * 重启单行 VO (SPEC_RESTART §5) — 镜像 {@code ReleaseItemVO} (去版本链/落位/
 * 备份/传输列). 可空面: processName 联查 miss / stage·failStage·errorCategory·
 * errorMessage 未执行前缺席 / 起止与耗时未开始前缺席.
 *
 * @author Yanglf
 */
public record RestartItemVO(
        String id,
        String restartId,
        String batchId,
        Integer rowNum,
        String processId,
        String processName,
        String ip,
        String username,
        String deployPath,
        List<String> clusters,
        RestartItemStatus status,
        RestartItemStage stage,
        RestartItemStage failStage,
        ReleaseErrorCategory errorCategory,
        String errorMessage,
        String stageStatesJson,
        Long durationMs,
        Instant startedAt,
        Instant finishedAt,
        Instant createTime
) {
}
