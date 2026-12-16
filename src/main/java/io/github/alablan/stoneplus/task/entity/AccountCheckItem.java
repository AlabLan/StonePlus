package io.github.alablan.stoneplus.task.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 账号检查类 op 子项实体 (checkSsh / getExpireTime 共用).
 * <p>
 * 继承 {@link CreateOnlyBaseEntity} (id + createTime), insert-only.
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 需显式 set createTime.
 * <p>
 * 反查示例:
 * <pre>{@code
 * SELECT i.* FROM account_check_item i
 * JOIN task t ON t.id = i.task_id
 * WHERE i.account_id = ? AND t.op_name = 'checkSsh'
 * ORDER BY i.create_time DESC LIMIT 1;
 * }</pre>
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("account_check_item")
public class AccountCheckItem extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> task.id */
    @TableField("task_id")
    private String taskId;

    /** 账号 ID (反查主键) */
    @TableField("account_id")
    private String accountId;

    /** 所属主机 ID */
    @TableField("host_id")
    private String hostId;

    @TableField("ip")
    private String ip;

    @TableField("username")
    private String username;

    @TableField("port")
    private Integer port;

    // ============== 结果 ==============

    @TableField("success")
    private Boolean success;

    /** FailureCategory name (失败时) */
    @TableField("category")
    private String category;

    @TableField("error_message")
    private String errorMessage;

    /** op 结果数据 JSON (成功时, 按 op_name 语义解读) */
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
