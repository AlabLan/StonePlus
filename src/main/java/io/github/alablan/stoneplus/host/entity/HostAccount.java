package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.annotation.EnumValue;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 主机账号.
 * <p>
 * 一台机器可拥有多个账号 (ROOT / SUDO / NORMAL), 每个账号独立管理密码、过期时间、连通性.
 * <p>
 * 唯一性: (ip, username) - 与 SSH 框架 {@code HostIdentity} 对齐.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host_account")
public class HostAccount extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属 host.id (逻辑外键, 由业务层维护一致性) */
    @TableField("host_id")
    private String hostId;

    /** 冗余 host.ip - SSH 框架按 (ip, username) 直查, 免 JOIN */
    @TableField("ip")
    private String ip;

    /** SSH 用户名 */
    @TableField("username")
    private String username;

    /** 密码 (AES-128-CBC 加密) */
    @TableField("password")
    private String password;

    /** 账号权限类型 */
    @TableField("account_type")
    private AccountType accountType;

    /** 密码过期时间 (UTC) */
    @TableField("password_expire_time")
    private Instant passwordExpireTime;

    /** 1=待异步查询真实过期时间, 0=已确认 */
    @TableField("password_expire_pending")
    private Boolean passwordExpirePending;

    /** 最后一次 checkSsh 验证时间 (UTC) */
    @TableField("last_check_time")
    private Instant lastCheckTime;

    /** 最后一次 checkSsh 结果 (见 {@link CheckResult}) */
    @TableField("last_check_result")
    private CheckResult lastCheckResult;

    /**
     * 最后一次 checkSsh 失败的分类 (见 {@link FailureCategory}).
     * NULL = 未做过 checkSsh OR 上次成功.
     * <p>
     * {@link EnumValue} 保证 MyBatis-Plus 写入时取 {@code name()} 字符串,
     * 与 DB 列 {@code varchar(32)} 兼容.
     */
    @TableField("last_check_category")
    private FailureCategory lastCheckCategory;
}