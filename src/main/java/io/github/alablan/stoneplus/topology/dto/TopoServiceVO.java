package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;

import java.time.Instant;

/**
 * 服务集 VO (instanceCount / clusterCount / unclusteredCount 供目录列、删除前提示与总览;
 * clusterCount = 实例部署的 distinct 集群数, unclusteredCount = 未指定集群的实例数;
 * Service 层批量补齐防 N+1).
 */
public record TopoServiceVO(String id, String name, TopoServiceCategory category, String description,
        String domainId, String domainName,
        long instanceCount, long clusterCount, long unclusteredCount,
        Instant createTime, Instant updateTime) {
}
