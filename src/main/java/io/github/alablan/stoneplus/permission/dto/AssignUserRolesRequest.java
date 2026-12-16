package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 用户-角色分配请求 (全量替换语义).
 *
 * @author Yanglf
 */
public record AssignUserRolesRequest(
        @NotEmpty List<String> roleCodes
) {
    public AssignUserRolesRequest {
        roleCodes = List.copyOf(roleCodes);
    }
}
