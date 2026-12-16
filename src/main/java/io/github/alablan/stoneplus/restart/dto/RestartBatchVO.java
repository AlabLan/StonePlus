package io.github.alablan.stoneplus.restart.dto;

import java.time.Instant;
import java.util.List;

/**
 * 重启批次 VO (SPEC_RESTART §5) — 镜像 {@code ReleaseBatchVO}.
 *
 * @author Yanglf
 */
public record RestartBatchVO(
        String id,
        String restartId,
        Integer seq,
        String name,
        Integer itemCount,
        String status,
        Instant startedAt,
        Instant finishedAt,
        Instant createTime
) {
}
