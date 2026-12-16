package io.github.alablan.stoneplus.task.dto;

import io.github.alablan.stoneplus.task.estimate.TaskEstimate;
import io.github.alablan.stoneplus.task.entity.Task;
import lombok.Data;

/**
 * task 详情 VO.
 * <p>
 * 纯 task 表级信息 (进度统计 + 状态 + 计时) + 运行预估 (SPI 现算, 不存表).
 * 子项 (item) 查询已下沉到各业务 Controller:
 * <ul>
 *   <li>{@code /accounts/check-items?taskId=xxx} — 账号检查类</li>
 *   <li>{@code /host/collect-items?taskId=xxx} — 主机采集类</li>
 * </ul>
 *
 * @author Yanglf
 */
@Data
public class TaskDetailVO {

    private TaskVO task;

    /**
     * 运行预估 (2026-11-27): estimatedSec 确定上界 + title/hint 档位文案.
     * 仅 RUNNING/PENDING 且 op 有贡献者时非 null; 终态与无预估 op 为 null.
     */
    private TaskEstimate estimate;

    public static TaskDetailVO of(Task task) {
        TaskDetailVO vo = new TaskDetailVO();
        vo.task = TaskVO.from(task);
        return vo;
    }
}