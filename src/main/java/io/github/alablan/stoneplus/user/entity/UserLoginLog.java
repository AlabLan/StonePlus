package io.github.alablan.stoneplus.user.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 登录尝试日志 (SPEC §2.3).
 * <p>
 * 继承 {@link CreateOnlyBaseEntity} — 仅 insert, 无 update_time.
 * 记所有登录尝试 (含失败); {@code failureReason} 仅 success=0 时填.
 * 失败 user 找不到时 {@code userId = NULL}, 但 {@code username} 仍记录尝试的用户名.
 *
 * @author Yanglf
 */
@Getter
@Setter
@TableName("user_login_log")
public class UserLoginLog extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> user.id; 用户名不存在时 NULL */
    private String userId;
    /** 尝试登录的用户名 (即使失败也记, 大小写敏感) */
    private String username;
    /** true=成功, false=失败 */
    private Boolean success;
    private LoginFailureReason failureReason;
    private String ip;
    private String device;
    private String browser;
    private String os;
    /** 成功后回填 user_session.id; 失败=NULL */
    private String sessionId;
    private Instant loginAt;
}