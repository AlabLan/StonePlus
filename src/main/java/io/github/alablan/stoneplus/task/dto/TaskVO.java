package io.github.alablan.stoneplus.task.dto;

import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * task 列表 / 详情 VO.
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TaskVO {

    private String id;
    private String opName;
    private TaskStatus status;
    private TaskTriggerType triggerType;
    private String triggerReason;
    private String operator;
    private String scheduledTaskId;

    private Integer totalCount;
    private Integer successCount;
    private Integer failedCount;
    private Integer skippedCount;

    private Integer retryCount;
    private Integer maxRetry;
    private Integer timeoutSec;
    private String errorMessage;

    private Instant startedAt;
    private Instant finishedAt;
    private Instant createTime;

    public static TaskVO from(Task task) {
        if (task == null) return null;
        return new TaskVO(
                task.getId(),
                task.getOpName(),
                task.getStatus(),
                task.getTriggerType(),
                task.getTriggerReason(),
                task.getOperator(),
                task.getScheduledTaskId(),
                task.getTotalCount(),
                task.getSuccessCount(),
                task.getFailedCount(),
                task.getSkippedCount(),
                task.getRetryCount(),
                task.getMaxRetry(),
                task.getTimeoutSec(),
                task.getErrorMessage(),
                task.getStartedAt(),
                task.getFinishedAt(),
                task.getCreateTime()
        );
    }

    /**
     * 刚提交任务的最小 VO, 状态必为 {@link TaskStatus#PENDING}.
     */
    public static TaskVO pending(String id, int totalCount) {
        TaskVO vo = new TaskVO();
        vo.setId(id);
        vo.setStatus(TaskStatus.PENDING);
        vo.setTotalCount(totalCount);
        return vo;
    }
}