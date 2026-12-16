package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 更新逻辑服务 Request (全量字段, 与创建同型; 改名走查重排除自身). */
public record TopoServiceUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @NotNull TopoServiceCategory category,
        @Size(max = 255) String description,
        String domainId) {
}
