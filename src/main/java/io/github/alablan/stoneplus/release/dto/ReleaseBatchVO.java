package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseBatchStatus;

import java.time.Instant;

/**
 * 发布批次 VO (SPEC_RELEASE_ROLLBACK §8 详情三读 / §10.3 批次进度条).
 *
 * @param id         批次 id
 * @param releaseId  发布单 id
 * @param seq        批次序号 (从 1 起)
 * @param name       批名 (如 "金丝雀")
 * @param itemCount  批内行数
 * @param status     PENDING / RUNNING / DONE / FAILED / SKIPPED
 * @param startedAt  开始时间
 * @param finishedAt 结束时间
 * @param createTime 创建时间
 * @author Yanglf
 */
public record ReleaseBatchVO(
        String id,
        String releaseId,
        Integer seq,
        String name,
        Integer itemCount,
        ReleaseBatchStatus status,
        Instant startedAt,
        Instant finishedAt,
        Instant createTime
) {
}
