package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 设置角色父继承集请求 (v3 块4) — PUT 全量替换语义.
 *
 * @param parentCodes 父角色码集 (空列表 = 清空全部父继承)
 * @author Yanglf
 */
public record SetRoleParentsRequest(
        @NotNull @Size(max = 16) List<String> parentCodes
) {
    public SetRoleParentsRequest {
        parentCodes = parentCodes == null ? List.of() : List.copyOf(parentCodes);
    }
}
