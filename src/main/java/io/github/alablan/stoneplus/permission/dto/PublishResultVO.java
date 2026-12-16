package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 发布回执 (POST /admin/permission/publish).
 *
 * @param snapshotId            新快照 id (= 本次生效集, is_head=1)
 * @param prePublishSnapshotId  发布前自动快照 id (被替换的旧生效集)
 * @param publishedCount        发布的 p 行数
 * @param added                 相对旧生效集新增的策略行 (规整文本)
 * @param removed               相对旧生效集移除的策略行
 * @author Yanglf
 */
public record PublishResultVO(
        String snapshotId,
        String prePublishSnapshotId,
        int publishedCount,
        List<String> added,
        List<String> removed
) {
    public PublishResultVO {
        added = added == null ? List.of() : List.copyOf(added);
        removed = removed == null ? List.of() : List.copyOf(removed);
    }
}
