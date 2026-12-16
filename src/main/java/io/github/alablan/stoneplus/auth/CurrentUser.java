package io.github.alablan.stoneplus.auth;

/**
 * 当前已登录用户身份 (SPEC §3.2).
 * <p>
 * 由 {@link AuthFilter} 解析 token 后写入 {@link SecurityContext},
 * Controller / Service 通过 {@code SecurityContext.get()} 拿到.
 * <p>
 * v3 起不再携带主角色: 用户-角色多对多由 casbin g 行唯一表达
 * (SPEC_PERMISSION_SYSTEM §0.2 v3 决策), 需要角色集的场景由
 * permission 包现查 g 行 (403 解释 / /auth/me / 登录响应).
 *
 * @param userId    用户主键
 * @param username 登录名
 * @param token     当前会话 token
 * @param sessionId 当前会话主键 (user_session.id)
 * @author Yanglf
 */
public record CurrentUser(
        String userId,
        String username,
        String token,
        String sessionId
) {
}
