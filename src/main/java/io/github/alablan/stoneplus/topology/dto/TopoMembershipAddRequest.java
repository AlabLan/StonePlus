package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 补挂集群 Request (共享中间件场景: 已归属服务的实例加入更多集群).
 * 幂等: 已存在的 (instance, cluster) 对静默跳过.
 */
public record TopoMembershipAddRequest(
        @NotEmpty List<String> clusterIds) {
}
