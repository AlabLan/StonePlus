package io.github.alablan.stoneplus.task.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 通用异步任务实体. 继承 {@link CreateOnlyBaseEntity}, insert-only 事件流
 * (无 {@code update_time}, 与 {@code host_label_relation} 等同类表一致).
 * <p>
 * 时间字段一律应用层填 UTC, 走 {@code UtcInstantTypeHandler}; 严禁 MySQL {@code NOW()} 兜底.
 * 不继承 {@code BaseEntity} 是因为 Worker 用 CAS 抢锁, 不依赖 MyBatis-Plus 乐观锁.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("task")
public class Task extends CreateOnlyBaseEntity {

    /** 操作名 (e.g. "collectHostInfo" / "checkSsh") */
    @TableField("op_name")
    private String opName;

    @TableField("status")
    private TaskStatus status;

    /**
     * 注入 {@code @type} 字段的 config, 复用 {@link io.github.alablan.stoneplus.ssh.core.SshOperationConfig}
     * 多态反序列化.
     */
    @TableField("config_json")
    private String configJson;

    @TableField("trigger_type")
    private TaskTriggerType triggerType;

    /** 触发原因 (TaskTriggerReason.code() 值) */
    @TableField("trigger_reason")
    private String triggerReason;

    /** 操作者 (e.g. "yanglf" / "system:event" / "system:scheduled") */
    @TableField("operator")
    private String operator;

    /** 定时调度 ID (非空=定时触发, 含空集 SKIPPED 终态行), 执行历史反查 */
    @TableField("scheduled_task_id")
    private String scheduledTaskId;

    @TableField("total_count")
    private Integer totalCount;

    @TableField("success_count")
    private Integer successCount;

    @TableField("failed_count")
    private Integer failedCount;

    @TableField("skipped_count")
    private Integer skippedCount;

    @TableField("retry_count")
    private Integer retryCount;

    @TableField("max_retry")
    private Integer maxRetry;

    /** 任务级超时 (覆盖 op 默认 5 分钟) */
    @TableField("timeout_sec")
    private Integer timeoutSec;

    @TableField("error_message")
    private String errorMessage;

    /** 任务开始执行时间 (UTC) */
    @TableField("started_at")
    private Instant startedAt;

    /** 任务结束时间 (UTC) */
    @TableField("finished_at")
    private Instant finishedAt;
}
