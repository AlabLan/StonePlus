package io.github.alablan.stoneplus.file.dto;

import java.util.List;

/**
 * DELETE /files 响应.
 * <p>
 * 单条失败不中止 (中止会留半删状态, 而半删状态用户无法二次清理 — SPEC §4.8),
 * 删完并汇总失败清单, 前端按原因分组展示.
 *
 * @param deletedCount 成功删除条目数
 * @param failedCount  失败条目数
 * @param failures     失败明细
 * @author Yanglf
 */
public record DeleteResult(
        int deletedCount,
        int failedCount,
        List<DeleteFailure> failures
) {
}
