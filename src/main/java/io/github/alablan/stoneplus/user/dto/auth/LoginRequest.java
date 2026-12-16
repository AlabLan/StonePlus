package io.github.alablan.stoneplus.user.dto.auth;

import jakarta.validation.constraints.NotBlank;

/**
 * 登录请求 (SPEC §4.1 POST /auth/login).
 * <p>
 * 用户名密码登录. 用户不存在 / 密码错 / LOCKED 统一返回 UNAUTHORIZED + message="用户名或密码错误"
 * (防枚举); 底层写 {@code user_login_log.failure_reason} 区分.
 *
 * @author Yanglf
 */
public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password
) {
}