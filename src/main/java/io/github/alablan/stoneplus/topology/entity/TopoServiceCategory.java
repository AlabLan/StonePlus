package io.github.alablan.stoneplus.topology.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 服务集类别 (topo_service.category).
 * <p>
 * 固定枚举而非自建字典: 类别的价值在"所有人用同一套词筛选", 自建字典会腐化
 * (DB/数据库/mysql 三个并存); 细节差异交给标签 (多值弱约束), 不放宽类别 (单值强约束).
 * <p>
 * 收编规则: 某类技术栈在环境里有 2~3 个以上服务集才值得单列, 不足的进 OTHER.
 * 单列标准按"运维处置方式"划分, 为后续发版按类别给默认策略留口
 * (业务应用滚动重启 / 数据库需计划停机窗口 / 消息先停生产者).
 * 新增类别 = 加枚举常量 (DB 列 varchar, 无需迁移).
 *
 * @author Yanglf
 */
public enum TopoServiceCategory {
    /** 业务应用与后台任务 worker (随版本频繁发版, 默认类) */
    APP,
    /** 网关 (nginx / api-gateway / 负载均衡等流量入口) */
    GATEWAY,
    /** 数据库 (MySQL / OceanBase / PG / Mongo) */
    DB,
    /** 缓存 (Redis / Memcached) */
    CACHE,
    /** 消息队列 (Kafka / RocketMQ / RabbitMQ) */
    MQ,
    /** 搜索引擎 (Elasticsearch / OpenSearch) */
    SEARCH,
    /** 注册中心 (Nacos / ZooKeeper / Consul / ETCD) */
    REGISTRY,
    /** 其他 */
    OTHER;

    @EnumValue
    @JsonValue
    private final String code;

    TopoServiceCategory() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
