package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * 批量改归属 Request (集群/服务集共用).
 *
 * @param ids      目标 id 列表 (集群 id 或服务集 id)
 * @param domainId 目标域 id; null = 清空归属 (改为未归属). 非 null 时须是存在的域 (Service 层校验).
 */
public record TopoDomainAssignRequest(
        @NotEmpty @Size(max = 200) java.util.List<String> ids,
        String domainId) {
}
