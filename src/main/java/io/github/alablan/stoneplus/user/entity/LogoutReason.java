package io.github.alablan.stoneplus.user.entity;

/**
 * 登出原因 (SPEC §2.2 写入 {@code user_session.logout_reason}).
 * <p>
 * {@code USER_LOGOUT} 由用户主动登出; {@code ADMIN_FORCE} 由管理员强制下线;
 * {@code PASSWORD_CHANGED} / {@code PROFILE_CHANGED} 由用户改密/改 profile 触发 (踢该用户所有 session);
 * {@code ADMIN_PASSWORD_RESET} 由管理员重置密码触发;
 * {@code ADMIN_BATCH_KICK} 由管理员批量踢出"login_at 早于某时间点"的在线会话.
 *
 * @author Yanglf
 */
public enum LogoutReason {
    USER_LOGOUT,
    ADMIN_FORCE,
    PASSWORD_CHANGED,
    PROFILE_CHANGED,
    ADMIN_PASSWORD_RESET,
    ADMIN_BATCH_KICK
}