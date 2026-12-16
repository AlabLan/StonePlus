package io.github.alablan.stoneplus.user.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户活跃会话 (SPEC §2.2).
 * <p>
 * 继承 {@link CreateOnlyBaseEntity} — 仅 insert, 无 update_time.
 * {@code logoutAt IS NULL} 表示在线; AuthFilter 用 {@code ukToken} O(1) 校验.
 *
 * @author Yanglf
 */
@Getter
@Setter
@TableName("user_session")
public class UserSession extends CreateOnlyBaseEntity {

    private String userId;
    private String token;
    private String ip;
    private String device;
    private String browser;
    private String os;
    private Instant loginAt;
    /** NULL = 在线 */
    private Instant logoutAt;
    private LogoutReason logoutReason;
}