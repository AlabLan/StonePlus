package io.github.alablan.stoneplus.schedule.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户自定义定时任务 — 业务表唯一真相源, Quartz 只做闹钟.
 * <p>
 * 不落 next/last fire 业务时间字段 (违反时间字段规范精神): 触发点由 Quartz
 * 实时查, 执行史由 task 表 ({@code scheduled_task_id} 反查) 管.
 * <p>
 * 需要 update (启停 / 改 cron) → 继承 {@link BaseEntity}; 审计字段 ({@code create_by}) 与
 * 独立 {@code creator} 列均由当前登录用户填充 (Controller 经 OperatorUtils 显式写 creator,
 * AuditFillHandler 自动写 create_by; 无登录上下文兜底 "system").
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scheduled_task")
public class ScheduledTask extends BaseEntity {

    /** 调度名称 (前端展示) */
    @TableField("name")
    private String name;

    /** 执行的 SshOperation: checkSsh / getExpireTime / resetExpiry / collectHostInfo */
    @TableField("op_name")
    private String opName;

    /** 两态目标 JSON: {"mode":"ALL"} 或 {"mode":"SPECIFY","ids":[...]}, 见 TargetFilter */
    @TableField("target_filter")
    private String targetFilter;

    /** Quartz cron 表达式 */
    @TableField("cron_expression")
    private String cronExpression;

    /** cron 时区 (触发时按此时区解释 cron) */
    @TableField("timezone")
    private String timezone;

    /** 1=已注册到 Quartz, 0=停用 (禁用绝不触发, Job 侧守卫兜底) */
    @TableField("enabled")
    private Boolean enabled;

    /** 创建者用户名 (SecurityContext 取, 兜底 system; AuditFillHandler 恒填 system, 故独立列) */
    @TableField("creator")
    private String creator;
}
