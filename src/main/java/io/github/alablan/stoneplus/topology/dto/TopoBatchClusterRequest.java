package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 批量加入集群请求 (批量加入页 clu 模式提交): 纳管 id × 集群[], 增量语义.
 * <p>
 * 用 processId 而非 topo_instance.id: 前端两种模式统一以纳管 id 为勾选键,
 * 服务层经 uk_process_id 解析实例 (未加入服务集的纳管 id → 行级 skip).
 *
 * @author Yanglf
 */
public record TopoBatchClusterRequest(
        @NotEmpty(message = "processIds 不能为空") List<String> processIds,
        @NotEmpty(message = "clusterIds 不能为空") List<String> clusterIds) {
}
