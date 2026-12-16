package io.github.alablan.stoneplus.user.entity;

/**
 * 登录失败原因 (SPEC §2.3 写入 {@code user_login_log.failure_reason}).
 * <p>
 * 仅 success=0 时填. 其它异常 (DB 故障等) 不写 log, 走应用层 {@code log.error}.
 *
 * @author Yanglf
 */
public enum LoginFailureReason {
    /** 用户名不存在 */
    USER_NOT_FOUND,
    /** 密码错 */
    PASSWORD_INCORRECT,
    /** 账号 LOCKED */
    USER_LOCKED
}