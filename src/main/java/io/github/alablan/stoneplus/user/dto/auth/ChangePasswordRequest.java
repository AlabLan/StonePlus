package io.github.alablan.stoneplus.user.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 改自己密码请求 (SPEC §4.2 PUT /auth/password).
 * <p>
 * 校验:
 * <ul>
 *     <li>{@code oldPassword} BCrypt 校验 → 失败抛 {@code USER_OLD_PASSWORD_INCORRECT}</li>
 *     <li>{@code newPassword} 强度 (8-32 位, 含字母+数字)</li>
 * </ul>
 * 副作用: 修改成功后踢该用户所有 session (含当前 session, 用户需重新登录).
 *
 * @author Yanglf
 */
public record ChangePasswordRequest(
        @NotBlank String oldPassword,

        @NotBlank
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d!@#$%^&*_+\\-]{8,32}$",
                message = "密码强度不足 (8-32 位, 含字母与数字, 允许 !@#$%^&* _ + -)")
        String newPassword
) {
}