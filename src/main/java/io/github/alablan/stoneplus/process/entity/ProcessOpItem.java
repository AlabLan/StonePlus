package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 进程纳管 op 子项 (processStart / processStop / processRestart 共用).
 * <p>
 * 与 {@code account_check_item} / {@code host_collect_item} 同模式 — 让任务详情
 * 能像其他 ops 一样展示"发起的命令 + 执行结果" (command_log JSON).
 * 继承 {@link CreateOnlyBaseEntity}, insert-only.
 *
 * <h2>result_data</h2>
 * 业务结果 JSON, e.g. start: {@code {"matchCount":2,"code":"START_MATCH_MULTI"}},
 * stop: {@code {"code":"STOPPED_BY_USER","pid":32294}}.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_op_item")
public class ProcessOpItem extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> task.id */
    @TableField("task_id")
    private String taskId;

    /** opName (processStart / processStop / processRestart) */
    @TableField("op_name")
    private String opName;

    /** 逻辑外键 -> process_managed.id (反查: 该纳管最近一次启停) */
    @TableField("process_id")
    private String processId;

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

    /** 业务结果 JSON (matchCount / code / pid 等) */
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
