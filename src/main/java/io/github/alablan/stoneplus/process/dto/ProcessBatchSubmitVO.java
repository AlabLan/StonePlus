package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.task.dto.TaskVO;

import java.util.List;

/**
 * 通用服务批量操作提交结果 VO (4 个批量端点共用响应体, 2026-10-27).
 * <p>
 * {@link #accepted} = 通过提交侧校验、实际进入本轮批量 task 的 processId
 * (保序去重后); {@link #skipped} = 被剔除的条目 (状态门/存在性不满足);
 * {@link #task} = 提交成功的 task (含 taskId, totalCount = accepted.size()).
 *
 * @param accepted 实际进 task 的 processId 列表
 * @param skipped  提交侧被跳过的条目明细
 * @param task     批量 task (一个 task 装 N 个 item); 非空 — 全部不合格时
 *                 走 400 快速失败, 不返回本 VO
 * @author Yanglf
 */
public record ProcessBatchSubmitVO(
        List<String> accepted,
        List<ProcessBatchSkipVO> skipped,
        TaskVO task) {
}
