package io.github.alablan.stoneplus.user.dto.vo;

import io.github.alablan.stoneplus.user.entity.LogoutReason;

import java.time.Instant;
import java.util.List;

/**
 * 活跃会话视图 (SPEC §4.3 GET /admin/sessions).
 * <p>
 * {@code maskedToken} = token 前 8 字符 (足够辨识, 不暴露完整密钥).
 * <p>
 * v3: {@code role} 单值 → {@code roles} 角色码列表 (g 行权威,
 * 由 Controller 层经绑定服务批量回填).
 *
 * @author Yanglf
 */
public record SessionVO(
        String sessionId,
        String maskedToken,
        String userId,
        String username,
        List<String> roles,
        String ip,
        String device,
        String browser,
        String os,
        Instant loginAt,
        Instant logoutAt,
        LogoutReason logoutReason
) {
    public SessionVO {
        roles = roles == null ? null : List.copyOf(roles);
    }

    /** 拷贝并回填 roles (供 Controller 批量填充). */
    public SessionVO withRoles(List<String> roleCodes) {
        return new SessionVO(sessionId, maskedToken, userId, username, roleCodes,
                ip, device, browser, os, loginAt, logoutAt, logoutReason);
    }
}
