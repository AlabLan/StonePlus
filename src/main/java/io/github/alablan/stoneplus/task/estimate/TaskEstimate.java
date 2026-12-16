package io.github.alablan.stoneplus.task.estimate;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 任务运行预估 (随 TaskDetailVO 下发, 前端运行中遮罩直接渲染).
 * <p>
 * title/hint 已在后端按 op × 档位分支生成 (数字插值自 yml 实际配置),
 * 前端零拼接; estimatedSec 是<b>确定上界</b> (预算全额 + 命令正常耗时),
 * 倒计时 = startedAt + estimatedSec − now, 归零不告警只隐藏数字
 * (长尾由 hint 文案兜底, 见 {@link TaskEstimateContributor} 口径说明).
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TaskEstimate {

    /** 预计最长耗时 (秒, 确定上界) */
    private Integer estimatedSec;

    /** 遮罩大标题 (如「正在强制停止」) */
    private String title;

    /** 流程预告文案 (数字已插值, 可直接展示) */
    private String hint;
}
