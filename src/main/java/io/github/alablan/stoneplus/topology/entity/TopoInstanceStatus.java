package io.github.alablan.stoneplus.topology.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 拓扑实例状态 (topo_instance.status).
 * <p>
 * 语义对齐仓库"无软删除, 禁用走 status"惯例: DISABLED = 冻结
 * (P0 仅标记; P2 发版目标枚举时排除冻结实例), 不影响实例归属与成员关系.
 *
 * @author Yanglf
 */
public enum TopoInstanceStatus {
    ENABLED,
    DISABLED;

    @EnumValue
    @JsonValue
    private final String code;

    TopoInstanceStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
