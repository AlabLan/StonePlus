package io.github.alablan.stoneplus.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 创建定时调度 Request.
 * <p>
 * 校验职责划分: 格式校验 (jakarta validation) 在 Controller 层; 业务校验
 * (op 已注册 / cron 合法 / 时区合法) 在 {@code ScheduledTaskService}.
 *
 * @author Yanglf
 */
public record ScheduledTaskCreateRequest(
        @NotBlank(message = "调度名称必填") @Size(max = 64) String name,
        @NotBlank(message = "opName 必填") @Size(max = 64) String opName,
        @NotNull(message = "targetFilter 必填") TargetFilter targetFilter,
        @NotBlank(message = "cron 表达式必填") @Size(max = 120) String cronExpression,
        /** null = 默认时区 (stone-plus.task.schedule.default-timezone) */
        @Size(max = 64) String timezone
) {}
