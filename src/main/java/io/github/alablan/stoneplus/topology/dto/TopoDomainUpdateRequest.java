package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 更新业务域 Request (全量字段, 与创建同型; 改名走查重排除自身). */
public record TopoDomainUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 255) String description) {
}
