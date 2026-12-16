package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 角色授权集视图 (v3: own / inherited 拆分).
 * <p>
 * own = {@code permCodes} + {@code hasDraft} (草稿口径, 现状语义不动):
 * 草稿存在时 permCodes 来自草稿区, 否则来自 PUBLISHED.
 * {@code inherited} = 父链 BFS 闭包按父角色 PUBLISHED 口径聚合,
 * 每点标注最近来源角色 ({@code fromRoleCode} / {@code fromRoleName}).
 *
 * @param roleCode  角色码
 * @param permCodes own 授权 obj_code 集合 (草稿口径)
 * @param hasDraft  true = permCodes 来自草稿区 (存在未发布的草稿编辑)
 * @param inherited 继承授权明细 (r:ADMIN 的通配不参与展示)
 * @author Yanglf
 */
public record RoleGrantsVO(
        String roleCode,
        List<String> permCodes,
        boolean hasDraft,
        List<InheritedGrant> inherited
) {
    public RoleGrantsVO {
        permCodes = permCodes == null ? List.of() : List.copyOf(permCodes);
        inherited = inherited == null ? List.of() : List.copyOf(inherited);
    }

    /** 单条继承授权: 权限点 + 最近来源角色 (父链 BFS 最先命中者). */
    public record InheritedGrant(String permCode, String fromRoleCode, String fromRoleName) {
    }
}
