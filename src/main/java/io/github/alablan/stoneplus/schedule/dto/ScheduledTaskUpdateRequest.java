package io.github.alablan.stoneplus.schedule.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新定时调度 Request (字段可选, null 不改).
 * <p>
 * 启停不走本请求: 独立 {@code enable / disable} 端点 (enabled 由业务状态机管).
 *
 * @author Yanglf
 */
public record ScheduledTaskUpdateRequest(
        @Size(max = 64) String name,
        TargetFilter targetFilter,
        @Size(max = 120) String cronExpression,
        @Size(max = 64) String timezone
) {}
