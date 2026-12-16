package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 权限反查响应 (GET /admin/permission/effective).
 *
 * @param userId    目标用户
 * @param username  用户名
 * @param scope     PUBLISHED / DRAFT
 * @param viaChain  用户 → 角色 g 链路径 (含继承), 如 {@code ["u:1 → r:ADMIN → r:POWER_USER → r:USER → r:GUEST"]}
 * @param points    catalog 全量 × enforce 矩阵
 * @author Yanglf
 */
public record EffectiveResponse(
        String userId,
        String username,
        String scope,
        List<String> viaChain,
        List<EffectivePointVO> points
) {
    public EffectiveResponse {
        viaChain = viaChain == null ? List.of() : List.copyOf(viaChain);
        points = points == null ? List.of() : List.copyOf(points);
    }
}
