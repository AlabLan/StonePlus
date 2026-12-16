package io.github.alablan.stoneplus.file.dto;

import java.util.List;

/**
 * POST /files/delete-preview 响应.
 * <p>
 * 清单<b>只用于展示, 不参与执行</b> — 执行阶段必须重新遍历并逐条校验 (TOCTOU,
 * SPEC_FILE_MANAGEMENT §0.6 / §4.8).
 *
 * @param items        待删条目 (最多 deletePreviewItems 条, 缩进表示层级)
 * @param totalCount   遍历到的总条目数
 * @param truncated    展示被截断 (totalCount > items.size())
 * @param scanLimitHit 遍历触达条目 / 时间上限 — totalCount 不精确, 文案必须诚实说"未完全统计"
 * @author Yanglf
 */
public record DeletePreviewResponse(
        List<DeleteItem> items,
        int totalCount,
        boolean truncated,
        boolean scanLimitHit
) {
}
