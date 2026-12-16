package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 密码变更日志 (单表多源, SPEC_CHANGE_PASSWORD §2.3 / D18).
 * <p>
 * 覆盖两个来源: 主机侧 SSH 改密 ({@link ChangePasswordSource#HOST_SSH}, 走 task) 与
 * 库内存储密码编辑 ({@link ChangePasswordSource#PLATFORM_STORED}, 不走 task).
 * <p>
 * <strong>明文永不落表</strong>: {@link #oldPasswordCipher} / {@link #newPasswordCipher}
 * 都是 AES 密文 (与 {@code host_account.password} 同 key), 且<b>所有 API 一律不返回</b>
 * (查询投影显式 select 排除, 对齐 command_log 的处理方式). 保留它们的唯一目的:
 * <ul>
 *   <li>新密码列 —— 假失败时 (STATE_UNKNOWN: chpasswd 自称成功但 shadow 指纹未变化,
 *       而主机上可能已经改了) 这是<b>唯一能找回新密码的地方</b>, 故所有行都写</li>
 *   <li>老密码列 —— 事后回答"这次改密之前平台记的是哪个密码" (改密会让
 *       {@code host_account.password} 立即作废, 存量值不记就永远丢了)</li>
 * </ul>
 * <p>
 * 与 {@code host_account_check_log} / {@code reset_expiry_log} 的分工: 本表是密码变更专属
 * 审计, 不复用实现"检查/查询"语义的 check_log; 也不像 resetexpiry 那样"item 表 + 日志表"
 * 双写 —— 本表自身就是 changePassword 的 per-op item 表 (task_id 可空让它能容纳非任务来源).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("change_password_log")
public class ChangePasswordLog extends CreateOnlyBaseEntity {

    /** 来源 (HOST_SSH / PLATFORM_STORED) */
    @TableField("source")
    private ChangePasswordSource source;

    /** 所属任务 → task.id; PLATFORM_STORED 行恒 NULL */
    @TableField("task_id")
    private String taskId;

    /** 目标账号 ID → host_account.id */
    @TableField("account_id")
    private String accountId;

    @TableField("ip")
    private String ip;

    @TableField("port")
    private Integer port;

    /** 目标账号用户名 */
    @TableField("username")
    private String username;

    /** 发起人 (HOST_SSH = task.operator; PLATFORM_STORED = SecurityContext 当前人) */
    @TableField("operator")
    private String operator;

    /** 实际执行账号 ID (凭据降级后为准; 仅 HOST_SSH) → host_account.id */
    @TableField("executor_account_id")
    private String executorAccountId;

    /** 实际执行账号类型 (仅 HOST_SSH) */
    @TableField("executor_type")
    private String executorType;

    /** 使用方式: {@code CHPASSWD} (主机侧) / {@code MANUAL_EDIT} (库内编辑) */
    @TableField("strategy")
    private String strategy;

    /** 结果 (见 {@link CheckResult}); STATE_UNKNOWN 走 FAILED + category 区分 */
    @TableField("result")
    private CheckResult result;

    /** 失败分类 (见 {@link FailureCategory}); 成功 = NULL */
    @TableField("category")
    private FailureCategory category;

    /**
     * 是否有 shadow 级证据 (HOST_SSH: 指纹确认变更=1 / 指纹不可得=0).
     * <p>
     * 与 {@link #result} 正交: result 说"判定为成功", verified 说"这个判定有多硬".
     * 弱证据成功 (指纹不可得) 时 result=SUCCESS 但 verified=0, 运维据此决定要不要再人工核一遍.
     * PLATFORM_STORED 行恒 0 (不适用).
     */
    @TableField("verified")
    private Boolean verified;

    /** 平台存储密码是否已同步为本行新密码 (PLATFORM_STORED 恒 1) */
    @TableField("ciphertext_synced")
    private Boolean ciphertextSynced;

    /** 失败信息 (已脱敏; 对齐 Pipeline 480 截断) */
    @TableField("message")
    private String message;

    /** 改密前过期时间 (UTC); PLATFORM_STORED 恒 NULL */
    @TableField("before_expire_time")
    private Instant beforeExpireTime;

    /** 改密前是否永不过期; true 时 {@link #beforeExpireTime} 必须为 NULL */
    @TableField("before_never_expire")
    private Boolean beforeNeverExpire;

    /** 改密后过期时间 (UTC, 同连接 {@code chage -l} 回查值; 回查失败 = NULL) */
    @TableField("after_expire_time")
    private Instant afterExpireTime;

    /** 改密后是否永不过期; true 时 {@link #afterExpireTime} 必须为 NULL */
    @TableField("after_never_expire")
    private Boolean afterNeverExpire;

    /** 被覆盖前平台持有的密码 AES 密文快照 (所有 API 永不返回) */
    @TableField("old_password_cipher")
    private String oldPasswordCipher;

    /** 本次设置的新密码 AES 密文 (所有行都写, 含失败; 所有 API 永不返回) */
    @TableField("new_password_cipher")
    private String newPasswordCipher;

    /** 命令记录 JSON (仅 HOST_SSH; 命令串固定无密码, 指纹已脱敏) */
    @TableField("command_log")
    private String commandLog;
}
