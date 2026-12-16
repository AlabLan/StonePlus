package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.Size;

/**
 * 手动快照创建 / 快照备注编辑共用请求体 (Policy Inspector PV10/PV11, §1.1).
 * <p>
 * POST /snapshots: name 缺省自动生成; PUT /snapshots/{id}: 仅需提供要改的字段
 * (null = 不改); 快照内容 (snapshot_data/checksum) 任何路径都不可变.
 *
 * @author Yanglf
 */
public record SnapshotUpsertRequest(
        @Size(max = 128, message = "快照名称最长 128 字符")
        String name,

        @Size(max = 255, message = "快照备注最长 255 字符")
        String description
) {
}
