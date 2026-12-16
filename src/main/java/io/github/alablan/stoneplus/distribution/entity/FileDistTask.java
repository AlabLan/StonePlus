package io.github.alablan.stoneplus.distribution.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 文件分发任务主表 (SPEC_FILE_DISTRIBUTION §3.1) — 草稿即记录.
 * <p>
 * 状态机: DRAFT → PENDING → RUNNING → (SUCCESS|PARTIAL|FAILED|CANCELLED).
 * 草稿本身承载全部记录 (行集在 {@code file_dist_item}), 不进通用 task 表;
 * 重传覆盖 = 行集替换 + taskId 不变, 重跑 = 重新上传 (新任务).
 * <p>
 * 继承 {@link CreateOnlyBaseEntity} 与通用 task 的 Task 同一结论:
 * Worker 用 CAS 抢锁 (自定义 SQL), 不依赖 MyBatis-Plus 乐观锁;
 * 时间字段应用层填 UTC, 严禁 MySQL NOW().
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("file_dist_task")
public class FileDistTask extends CreateOnlyBaseEntity {

    @TableField("status")
    private FileDistTaskStatus status;

    /** 原始 Excel 文件名 (审计线索) */
    @TableField("upload_file_name")
    private String uploadFileName;

    /** 用户可读任务名称 (选填; 列表/详情标题展示, NULL 回退 upload_file_name) */
    @TableField("task_name")
    private String taskName;

    @TableField("operator")
    private String operator;

    @TableField("row_count")
    private Integer rowCount;

    @TableField("valid_count")
    private Integer validCount;

    @TableField("invalid_count")
    private Integer invalidCount;

    @TableField("preflight_status")
    private FileDistPreflightStatus preflightStatus;

    /** 最近一次预检时刻 (NULL = 从未预检, submit 拒绝) */
    @TableField("preflight_at")
    private Instant preflightAt;

    @TableField("success_count")
    private Integer successCount;

    @TableField("failed_count")
    private Integer failedCount;

    @TableField("skipped_count")
    private Integer skippedCount;

    @TableField("cancelled_count")
    private Integer cancelledCount;

    /** 任务级错误 (如"服务重启, 任务中断") */
    @TableField("error_message")
    private String errorMessage;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;

    @TableField("duration_ms")
    private Long durationMs;
}
