package io.github.alablan.stoneplus.user.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;

/**
 * 改自己邮箱 / 手机请求 (SPEC §4.2 PUT /auth/profile).
 * <p>
 * username 不允许自助修改 (账户身份混淆); 由 admin 在 {@code PUT /admin/users/{id}} 操作.
 * 副作用: 修改成功后踢该用户所有 session (含当前 session, 防 token 泄露后邮箱被换).
 *
 * @author Yanglf
 */
public record UpdateProfileRequest(
        @Email(message = "邮箱格式不合法",
                regexp = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")
        String email,

        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不合法")
        String phone
) {
}