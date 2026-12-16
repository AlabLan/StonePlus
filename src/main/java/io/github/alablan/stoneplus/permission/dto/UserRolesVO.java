package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 用户-角色绑定视图 (g 行直改直生效, D10).
 *
 * @author Yanglf
 */
public record UserRolesVO(
        String userId,
        List<String> roleCodes
) {
    public UserRolesVO {
        roleCodes = roleCodes == null ? List.of() : List.copyOf(roleCodes);
    }
}
