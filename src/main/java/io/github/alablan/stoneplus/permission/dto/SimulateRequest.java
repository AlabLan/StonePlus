package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.Map;

/**
 * 正向仿真请求 (POST /admin/permission/simulate).
 *
 * @param targetType  USER / ROLE
 * @param targetId    USER: userId; ROLE: roleCode
 * @param permCode    权限点编码
 * @param scope       DRAFT / PUBLISHED
 * @param ctxOverride ABAC 上下文覆盖 (Phase 2 仅透传, evalRule 仍短路; 无条件策略不受影响)
 * @author Yanglf
 */
public record SimulateRequest(
        @NotBlank @Pattern(regexp = "USER|ROLE") String targetType,
        @NotBlank String targetId,
        @NotBlank String permCode,
        @NotBlank @Pattern(regexp = "DRAFT|PUBLISHED") String scope,
        Map<String, Object> ctxOverride
) {
}
