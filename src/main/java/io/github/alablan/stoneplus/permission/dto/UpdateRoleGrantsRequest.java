package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 直改角色 PUBLISHED 授权集 (Phase 1 直改+审计; Phase 2 起改走草稿).
 *
 * @author Yanglf
 */
public record UpdateRoleGrantsRequest(
        @NotNull List<String> permCodes
) {
    public UpdateRoleGrantsRequest {
        permCodes = List.copyOf(permCodes);
    }
}
