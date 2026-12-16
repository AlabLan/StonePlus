package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 批量绑定 Request: 把纳管实例归入 (服务, 集群[]).
 * <p>
 * clusterIds 可空 — 允许先归属服务、集群暂缓 (初建期); 非空时逐个校验存在性.
 * 行级结果 (不存在 / 已归属) 走 skipped[], 不整单失败.
 */
public record TopoBindRequest(
        @NotEmpty List<@NotBlank String> processIds,
        @NotBlank String serviceId,
        List<String> clusterIds) {
}
