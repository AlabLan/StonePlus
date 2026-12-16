package io.github.alablan.stoneplus.process.dto;

/**
 * 通用服务批量操作 — 单条被跳过的明细 (提交侧 as-of-now 校验不通过, 2026-10-27).
 * <p>
 * skipped 条目<strong>不进 task</strong>; reason 为人类可读中文
 * (e.g. "当前状态=ACTIVE, 仅 DRAFT/STOPPED/FAILED/UNTRACKED 可启动"),
 * 前端在提交结果里直接展示.
 *
 * @param processId 被跳过的纳管 ID
 * @param name      服务名 (可能为 null — 记录已删除时查不到名字)
 * @param reason    跳过原因 (人类可读)
 * @author Yanglf
 */
public record ProcessBatchSkipVO(String processId, String name, String reason) {
}
