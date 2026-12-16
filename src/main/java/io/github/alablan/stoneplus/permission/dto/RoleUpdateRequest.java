package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 更新角色请求 (code 不可改由 path 固定; builtin 角色的 code 天然不改).
 *
 * @author Yanglf
 */
public record RoleUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 255) String description,
        /** null 不改; 0=禁用 / 1=启用. */
        @Min(0) @Max(1) Integer status
) {
}
