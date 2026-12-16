package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 角色父继承集视图 (v3 块4).
 *
 * @param roleCode 角色码
 * @param parents  父角色集 (g 行: r:{roleCode} → r:{parent.code})
 * @author Yanglf
 */
public record RoleParentsVO(
        String roleCode,
        List<ParentRole> parents
) {
    public RoleParentsVO {
        parents = parents == null ? List.of() : List.copyOf(parents);
    }

    /** 父角色摘要. */
    public record ParentRole(String code, String name) {
    }
}
