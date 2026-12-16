package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoClusterEnv;

import java.time.Instant;

/**
 * 集群 VO (memberCount / serviceCount 供目录列、删除前提示与总览;
 * serviceCount = 本集群覆盖的 distinct 服务集数; Service 层批量补齐防 N+1).
 */
public record TopoClusterVO(String id, String name, TopoClusterEnv env, String description,
        String domainId, String domainName,
        long memberCount, long serviceCount, Instant createTime, Instant updateTime) {
}
