package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoClusterEnv;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建集群 Request. 字段白名单: name / env / description, 不含审计字段. */
public record TopoClusterCreateRequest(
        @NotBlank @Size(max = 64) String name,
        TopoClusterEnv env,
        @Size(max = 255) String description,
        String domainId) {
}
