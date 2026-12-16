package io.github.alablan.stoneplus.task.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 主机采集类 op 子项实体 (collectHostInfo).
 * <p>
 * 继承 {@link CreateOnlyBaseEntity} (id + createTime), insert-only.
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 需显式 set createTime.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host_collect_item")
public class HostCollectItem extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> task.id */
    @TableField("task_id")
    private String taskId;

    /** 主机 ID (反查主键) */
    @TableField("host_id")
    private String hostId;

    @TableField("ip")
    private String ip;

    /** 实际使用的 SSH 账号 ID */
    @TableField("used_account_id")
    private String usedAccountId;

    // ============== 结果 ==============

    @TableField("success")
    private Boolean success;

    /** FailureCategory name (失败时) */
    @TableField("category")
    private String category;

    @TableField("error_message")
    private String errorMessage;

    /** op 结果数据 JSON */
    @TableField("result_data")
    private String resultData;

    /** 命令日志 JSON 数组 */
    @TableField("command_log")
    private String commandLog;

    // ============== 计时 ==============

    @TableField("elapsed_ms")
    private Long elapsedMs;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;
}
