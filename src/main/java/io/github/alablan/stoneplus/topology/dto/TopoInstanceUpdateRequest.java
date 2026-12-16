package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import jakarta.validation.constraints.Size;

/**
 * 更新实例绑定 Request (全字段可选, "不带即不动").
 * <p>
 * serviceId 传且与现值不同 = 改绑 (换归属服务, 集群成员关系跟随实例不动);
 * status / remark 可单独更新. 注意: 全局 update-strategy NOT_NULL, 传 null
 * 即"不带", remark 清空请传空串.
 */
public record TopoInstanceUpdateRequest(
        @Size(max = 20) String serviceId,
        TopoInstanceStatus status,
        @Size(max = 255) String remark) {
}
