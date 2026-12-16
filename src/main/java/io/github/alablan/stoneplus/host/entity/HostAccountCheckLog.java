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
 * 账号检查/查询历史 (统一表).
 * <p>
 * 用 {@link #checkType} 区分:
 * <ul>
 *     <li>{@code LOGIN_CHECK} - checkSsh 验证账号登录</li>
 *     <li>{@code EXPIRE_QUERY} - getExpireTime 查询密码过期时间</li>
 *     <li>{@code PASSWORD_RESET} - changePassword 重置密码</li>
 * </ul>
 * 仅 EXPIRE_QUERY 类型填充 {@link #expireTime} 字段.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host_account_check_log")
public class HostAccountCheckLog extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> host_account.id */
    @TableField("account_id")
    private String accountId;

    @TableField("check_type")
    private CheckType checkType;

    /** 校验执行时间 (UTC) */
    @TableField("check_time")
    private java.time.Instant checkTime;

    /** 校验结果 (见 {@link CheckResult}) */
    @TableField("result")
    private CheckResult result;

    /**
     * 结果分类 (见 {@link FailureCategory}).
     * 成功 = NULL; 失败 = 枚举 {@code name()}.
     * <p>
     * {@link EnumValue} 保证 MyBatis-Plus 写入时取 {@code name()} 字符串.
     */
    @TableField("category")
    private FailureCategory category;

    /**
     * 检测时使用的密码 (AES-128-CBC 加密, 与 host_account.password 同 key/同算法).
     * 审计用: 密码轮换后可追溯历史检测所用的密码. 加密形态留痕, 不存明文.
     */
    @TableField("password")
    private String password;

    @TableField("message")
    private String message;

    /** 仅 EXPIRE_QUERY: 真实查询到的过期时间 (UTC) */
    @TableField("expire_time")
    private Instant expireTime;
}
