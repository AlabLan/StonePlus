package io.github.alablan.stoneplus.user.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 注册请求 (SPEC §4.1 POST /auth/register).
 * <p>
 * 校验规则:
 * <ul>
 *     <li>username: {@code ^[A-Za-z][A-Za-z0-9_-]{3,19}$} (字母开头, 4-20 字符)</li>
 *     <li>password: 8-32 位, 含字母+数字, 允许 {@code !@#$%^&* _ + -} 特殊字符</li>
 *     <li>email: RFC 5322 简化正则, 写入时统一 lowercase</li>
 *     <li>phone: 中国大陆 {@code ^1[3-9]\d{9}$}</li>
 * </ul>
 *
 * @author Yanglf
 */
public record RegisterRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_-]{3,19}$",
                message = "用户名格式不合法 (字母开头, 4-20 字符)")
        String username,

        @NotBlank
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d!@#$%^&*_+\\-]{8,32}$",
                message = "密码强度不足 (8-32 位, 含字母与数字, 允许 !@#$%^&* _ + -)")
        String password,

        @NotBlank
        @Email(message = "邮箱格式不合法",
                regexp = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")
        String email,

        @NotBlank
        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不合法")
        String phone
) {
}