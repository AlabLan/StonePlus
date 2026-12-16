package io.github.alablan.stoneplus.host.dto.host;

import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.HostStatus;

import java.time.Instant;
import java.util.List;

/**
 * 主机详情 VO.
 * <p>
 * 用于 {@code GET /host/{id}} / {@code POST /host} / {@code PUT /host/{id}} / {@code GET /host/page} 等接口出参.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version} (BaseEntity 审计字段).
 * 保留运维字段 (lastCollectedAt / lastCollectError / lastCollectedByAccountId), 主机详情页需要展示.
 *
 * @author Yanglf
 */
public record HostDetailVO(
        String id,
        String ip,
        String secondIp,
        Integer sshPort,
        String hostname,
        String osType,
        String osDistribution,
        String osVersion,
        String kernelVersion,
        String arch,
        String cpuModel,
        Integer cpuPhysicalCores,
        Integer cpuLogicalCores,
        Long memoryTotalMb,
        Long diskTotalGb,
        String hypervisorType,
        String manufacturer,
        String productName,
        String serialNumber,
        String description,
        HostStatus status,
        CreatedSource createdSource,
        Instant lastCollectedAt,
        String lastCollectedByAccountId,
        String lastCollectError,
        /** 主机标签 id 列表 (来自 host_label_relation, 空 = 未打标签) */
        List<String> labelIds,
        Instant createTime,
        Instant updateTime
) {}
