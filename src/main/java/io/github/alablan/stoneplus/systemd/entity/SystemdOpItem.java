package io.github.alablan.stoneplus.systemd.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * systemd 服务纳管 op 子项 (systemdStart / systemdStop / systemdRestart / systemdStatusSync 共用).
 * <p>
 * 与 {@code process_op_item} / {@code account_check_item} / {@code host_collect_item} 同模式 —
 * 让任务详情能像其他 ops 一样展示"发起的命令 + 执行结果" (command_log JSON).
 * 继承 {@link CreateOnlyBaseEntity}, insert-only.
 *
 * <h2>result_data</h2>
 * 业务结果 JSON, e.g. start: {@code {"code":"START_OK","snapshot":{...}}},
 * sync: {@code {"code":"SYNC_OK","snapshot":{...}}}.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("systemd_op_item")
public class SystemdOpItem extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> task.id */
    @TableField("task_id")
    private String taskId;

    /** opName (systemdStart / systemdStop / systemdRestart / systemdStatusSync) */
    @TableField("op_name")
    private String opName;

    /** 逻辑外键 -> systemd_service.id (反查: 该纳管最近一次操作) */
    @TableField("service_id")
    private String serviceId;

    @TableField("host_id")
    private String hostId;

    @TableField("ip")
    private String ip;

    @TableField("username")
    private String username;

    // ============== 结果 ==============

    @TableField("success")
    private Boolean success;

    /** FailureCategory name (失败时) */
    @TableField("category")
    private String category;

    @TableField("error_message")
    private String errorMessage;

    /** 业务结果 JSON (code / snapshot 等) */
    @TableField("result_data")
    private String resultData;

    /** 命令日志 JSON (CommandRecord 数组: 序号/命令/exit/stdout/stderr/耗时) */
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
