package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 主机状态 (生命周期维度).
 * <p>
 * 与 {@link CreatedSource} 正交: 状态机只反映资产信息是否采集完整 / 是否被禁用,
 * 与"主机是怎么来的"无关.
 * <p>
 * 状态机迁移:
 * <pre>
 *   UNVERIFIED ──(资产采集成功)──→ VERIFIED
 *   UNVERIFIED ──(资产采集失败)──→ FAILED
 *   FAILED     ──(重新采集成功)──→ VERIFIED
 *   FAILED     ──(重新采集失败)──→ FAILED
 *   VERIFIED   ──(用户禁用)────→ DISABLED
 *   FAILED     ──(用户禁用)────→ DISABLED
 *   DISABLED   ──(用户启用)────→ UNVERIFIED
 * </pre>
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参统一为语义化字符串,
 * 前端可"复制粘贴回填" (例如 VO 的 {@code "UNVERIFIED"} 直接作为 query 参数回传).
 *
 * @author Yanglf
 */
public enum HostStatus {

    /** 已创建, 资产信息未通过 SSH 采集 (初始态) */
    UNVERIFIED,
    /** 资产信息已通过 SSH 完整采集 (基础 10 项非空, 见 {@link Host#isInfoComplete()}) */
    VERIFIED,
    /** 用户禁用, 不参与运维操作 */
    DISABLED,
    /** 最近一次资产采集失败, 可重试 */
    FAILED;

    @EnumValue
    @JsonValue
    private final String code;

    HostStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}