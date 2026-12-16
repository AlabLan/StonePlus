package io.github.alablan.stoneplus.user.dto.admin;

import io.github.alablan.stoneplus.user.entity.UserStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;

/**
 * 管理员修改任意用户请求 (SPEC §4.3 PUT /admin/users/{id}).
 * <p>
 * 所有字段可选 — 仅更新非 null 字段. 约束:
 * <ul>
 *     <li>username / email / phone 走 SPEC §6 校验</li>
 *     <li>email 强制 lowercase</li>
 *     <li>status ∈ {{@link UserStatus#ACTIVE}, {@link UserStatus#LOCKED}} —
 *         LOCKED 同时承担"拒绝注册 / 锁定用户 / 替代物理删除"语义</li>
 *     <li>目标 id = 当前 admin.id → status 不能改 LOCKED ({@code USER_CANNOT_LOCK_SELF})</li>
 *     <li>password 修改走"重置"语义, 不校验 oldPassword; 修改成功后踢该用户所有 session
 *         ({@code logout_reason=ADMIN_PASSWORD_RESET})</li>
 * </ul>
 *
 * @author Yanglf
 */
public record UpdateUserRequest(
        @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_-]{3,19}$",
                message = "用户名格式不合法 (字母开头, 4-20 字符)")
        String username,

        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d!@#$%^&*_+\\-]{8,32}$",
                message = "密码强度不足 (8-32 位, 含字母与数字, 允许 !@#$%^&* _ + -)")
        String password,

        @Email(message = "邮箱格式不合法",
                regexp = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")
        String email,

        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不合法")
        String phone,

        UserStatus status
) {
}