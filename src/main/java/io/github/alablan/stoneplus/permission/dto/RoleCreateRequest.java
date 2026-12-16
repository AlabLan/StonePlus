package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 创建角色请求.
 *
 * @author Yanglf
 */
public record RoleCreateRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,63}$", message = "角色码格式不合法 (大写字母/数字/下划线, 2-64 位)")
        String code,
        @NotBlank @Size(max = 64) String name,
        @Size(max = 255) String description
) {
}
