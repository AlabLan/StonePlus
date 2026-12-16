package io.github.alablan.stoneplus.user.dto.vo;

import io.github.alablan.stoneplus.user.entity.UserStatus;

import java.time.Instant;
import java.util.List;

/**
 * 用户视图对象 (SPEC §4.2 / §4.3 响应统一).
 * <p>
 * 不暴露 {@code passwordHash} / {@code version} 等敏感 / 内部字段.
 * <p>
 * v3 契约: {@code role} 单值 → {@code roles} 角色码列表 (casbin g 行权威,
 * 由 Controller 层批量回填; 用户管理列表/详情均返回). {@code permissions}
 * 仅 {@code GET /auth/me} 填充 (SPEC_PERMISSION_SYSTEM D15); 其余接口恒 null,
 * 全局 {@code non_null} 序列化约定下自动缺省, 不改变既有响应形态.
 *
 * @author Yanglf
 */
public record UserVO(
        String id,
        String username,
        String email,
        String phone,
        List<String> roles,
        UserStatus status,
        Instant lastLoginAt,
        String lastLoginIp,
        Instant createTime,
        List<String> permissions
) {
    public UserVO {
        roles = roles == null ? null : List.copyOf(roles);
        permissions = permissions == null ? null : List.copyOf(permissions);
    }

    /** 拷贝并填充 roles (供 /auth/me / 登录 / 管理端列表填充). */
    public UserVO withRoles(List<String> roleCodes) {
        return new UserVO(id, username, email, phone, roleCodes, status,
                lastLoginAt, lastLoginIp, createTime, permissions);
    }

    /** 拷贝并填充 permissions (供 /auth/me 使用, 其余字段原样保留). */
    public UserVO withPermissions(List<String> granted) {
        return new UserVO(id, username, email, phone, roles, status,
                lastLoginAt, lastLoginIp, createTime, granted);
    }
}
