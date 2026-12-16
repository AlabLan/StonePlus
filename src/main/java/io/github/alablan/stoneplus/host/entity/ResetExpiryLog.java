package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.annotation.EnumValue;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 账号密码延期历史 (独立表).
 * <p>
 * 用 {@link #result} + {@link #category} 表达延期成败与失败原因;用
 * {@code before_expire_time} / {@code after_expire_time} + 配对的
 * {@code before_never_expire} / {@code after_never_expire} 布尔标记对比延期前后状态.
 * <p>
 * <strong>never 标记的不变量</strong>:
 * <ul>
 *     <li>{@code before_never_expire=true} ⇒ {@code before_expire_time} 必须为 NULL</li>
 *     <li>{@code after_never_expire=true} ⇒ {@code after_expire_time} 必须为 NULL</li>
 * </ul>
 * Service 层 {@code IResetExpiryLogService} 在写库前强制维护这两个不变量.
 * <p>
 * 与 {@code host_account_check_log} 的分工:
 * <ul>
 *     <li>check_log — checkSsh / getExpireTime 通用查询的历史 (统一表)</li>
 *     <li>本表 — resetExpiry 专属历史, 含 target/executor 二元身份 + before/after 对比</li>
 * </ul>
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("reset_expiry_log")
public class ResetExpiryLog extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> host_account.id (被延期那个) */
    @TableField("account_id")
    private String accountId;

    /**
     * 逻辑外键 -> host_account.id (SSH 上去干活的账号).
     * <p>
     * 自操作 (ROOT/SUDO 给自己延期) 时与 {@link #accountId} 相同;NORMAL 账号由同 host
     * 特权账号代操作时为代操作账号 ID. 快速失败路径 (SSH 未建立) 时为 NULL.
     */
    @TableField("executor_account_id")
    private String executorAccountId;

    /** 延期结果 (见 {@link CheckResult}) */
    @TableField("result")
    private CheckResult result;

    /**
     * 失败分类 (见 {@link FailureCategory}).
     * <p>
     * 成功 = NULL;失败 = 枚举 {@code name()}.
     * {@link EnumValue} 保证 MyBatis-Plus 写入时取 {@code name()} 字符串.
     */
    @TableField("category")
    private FailureCategory category;

    /**
     * 延期使用的策略 (仅成功路径有值).
     * <p>
     * {@code CHAGE_D} — Strategy 1 主策略 {@code chage -d $(date) <user>};
     * {@code CHPASSWD} — Strategy 2 备用 {@code chpasswd} (原密码重设).
     */
    @TableField("strategy")
    private String strategy;

    /** 错误信息或策略链失败汇总 (500 字符) */
    @TableField("message")
    private String message;

    /**
     * 延期前的密码过期时间 (UTC). NULL + {@code before_never_expire=true} = 已确认永不过期.
     */
    @TableField("before_expire_time")
    private Instant beforeExpireTime;

    /** 延期前账号是否永不过期. true 时 {@link #beforeExpireTime} 必须为 NULL. */
    @TableField("before_never_expire")
    private Boolean beforeNeverExpire;

    /**
     * 延期后的密码过期时间 (UTC). 正常情况为 resetExpiry 任务成功后在<em>同一连接</em>
     * 回查 {@code chage -l} 的最新值; NULL 可能表示:
     * <ul>
     *     <li>延期失败 (此时 {@link #result}=FAILED)</li>
     *     <li>延期成功但 chage -l 回查失败 (实际值由 fan-out getExpireTime 写入的
     *         {@code host_account_check_log} type=EXPIRE_QUERY 体现)</li>
     *     <li>已确认永不过期 (此时 {@code after_never_expire=true})</li>
     * </ul>
     */
    @TableField("after_expire_time")
    private Instant afterExpireTime;

    /** 延期后账号是否永不过期. true 时 {@link #afterExpireTime} 必须为 NULL. */
    @TableField("after_never_expire")
    private Boolean afterNeverExpire;
}