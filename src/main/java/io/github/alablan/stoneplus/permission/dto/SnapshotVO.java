package io.github.alablan.stoneplus.permission.dto;

import java.time.Instant;

/**
 * 快照视图 (GET /admin/permission/snapshots) — 不携带 snapshot_data 全量.
 *
 * @param kind     快照类型 (V30: AUTO_PRE_PUBLISH/PUBLISH_HEAD/MANUAL)
 * @param operator 操作者 (V30; 老数据推不出为 null)
 * @author Yanglf
 */
public record SnapshotVO(
        String id,
        String name,
        String description,
        String kind,
        String operator,
        int policyCount,
        String checksum,
        boolean head,
        Instant createTime
) {
}
