package io.github.alablan.stoneplus.topology.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 集群环境 (topo_cluster.env).
 * <p>
 * 可空 — 集群名本身已能表达环境时允许不填, 不强制.
 * 总览矩阵按环境对集群列分组展示.
 *
 * @author Yanglf
 */
public enum TopoClusterEnv {
    PROD,
    TEST,
    DEV,
    UAT,
    OTHER;

    @EnumValue
    @JsonValue
    private final String code;

    TopoClusterEnv() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
