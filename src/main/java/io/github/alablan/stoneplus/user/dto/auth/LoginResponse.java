package io.github.alablan.stoneplus.user.dto.auth;

import io.github.alablan.stoneplus.user.entity.UserStatus;

import java.util.List;

/**
 * 登录成功响应 (SPEC §4.1 POST /auth/login 成功响应).
 * <p>
 * 返回 token + 当前用户快照 (id / username / roles / status), 前端用 token 后续请求
 * 走 {@code Authorization: Bearer <token>}.
 * <p>
 * v3 契约: {@code role} 单值 → {@code roles} 角色码列表 (casbin g 行权威);
 * {@code permissions}: SPEC_PERMISSION_SYSTEM D15 — 登录即下发权限点全集,
 * 前端据此驱动路由守卫 / 菜单过滤 / v-permission 按钮级控制.
 *
 * @author Yanglf
 */
public record LoginResponse(
        String token,
        String userId,
        String username,
        List<String> roles,
        UserStatus status,
        List<String> permissions
) {
    public LoginResponse {
        roles = roles == null ? null : List.copyOf(roles);
        permissions = permissions == null ? null : List.copyOf(permissions);
    }
}
