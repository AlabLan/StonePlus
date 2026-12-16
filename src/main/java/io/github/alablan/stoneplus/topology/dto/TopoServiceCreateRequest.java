package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 创建逻辑服务 Request. 字段白名单: name / category / description, 不含审计字段. */
public record TopoServiceCreateRequest(
        @NotBlank @Size(max = 64) String name,
        @NotNull TopoServiceCategory category,
        @Size(max = 255) String description,
        String domainId) {
}
