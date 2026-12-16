package io.github.alablan.stoneplus.topology.dto;

import java.time.Instant;

/**
 * 业务域 VO (clusterCount / serviceCount 供管理页计数与删除前提示; Service 层批量补齐防 N+1).
 */
public record TopoDomainVO(String id, String name, String description,
        long clusterCount, long serviceCount, Instant createTime, Instant updateTime) {
}
