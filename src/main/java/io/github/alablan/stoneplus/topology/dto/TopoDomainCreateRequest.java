package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建业务域 Request. 字段白名单: name / description, 不含审计字段. */
public record TopoDomainCreateRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 255) String description) {
}
