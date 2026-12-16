package io.github.alablan.stoneplus.permission.dto;

import java.time.Instant;

/**
 * 角色视图 (SPEC_PERMISSION_SYSTEM §5).
 *
 * @author Yanglf
 */
public record RoleVO(
        String id,
        String code,
        String name,
        String description,
        boolean builtin,
        Integer status,
        Instant createTime
) {
}
