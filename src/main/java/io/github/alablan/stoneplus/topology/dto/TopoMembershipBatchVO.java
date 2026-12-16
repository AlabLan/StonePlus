package io.github.alablan.stoneplus.topology.dto;

import java.util.List;

/**
 * 批量加入集群结果 — accepted 为成功追加成员关系的拓扑实例 id, skipped 为行级跳过明细
 * (reason 为用户可读文案, 镜像 {@link TopoBindSubmitVO} 的管线语义).
 *
 * @author Yanglf
 */
public record TopoMembershipBatchVO(List<String> accepted, List<TopoMembershipSkipVO> skipped) {

    public TopoMembershipBatchVO {
        accepted = accepted == null ? List.of() : List.copyOf(accepted);
        skipped = skipped == null ? List.of() : List.copyOf(skipped);
    }
}
