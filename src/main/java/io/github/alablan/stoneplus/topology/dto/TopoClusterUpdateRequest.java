package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoClusterEnv;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 更新集群 Request (全量字段, 与创建同型; 改名走查重排除自身). */
public record TopoClusterUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        TopoClusterEnv env,
        @Size(max = 255) String description,
        String domainId) {
}
