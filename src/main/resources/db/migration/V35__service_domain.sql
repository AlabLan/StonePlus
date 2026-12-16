-- ============================================================
-- V35: 业务域 (service domain) — 服务集与集群之上的组织维度
-- 版本: V35 (feature/topo-domain; 发版分支未发布, 顺延即可)
-- 数据库: MySQL 8.0+ / utf8mb4
--
-- 用途:
--   台账按业务域看, 解决"无关服务集在所有集群列陪跑空格"的痛点.
--   域是纯组织维度 (无权限隔离): 集群单域归属 (不可跨域), 服务集单域归属但
--   其实例可跨域部署 (成员关系 N:M 天然支持, 本迁移不碰实例/成员表).
--
-- 内容:
--   1. topo_domain              业务域
--   2. topo_cluster.domain_id   集群归属 (可空 = 未归属)
--   3. topo_service.domain_id   服务集归属 (可空 = 未归属)
--
-- 关键不变量:
--   - 集群不跨域: domain_id 单值列
--   - 服务集可跨域运行: domain_id 只是归类标签, 不参与实例归属/成员关系校验
--   - 同名服务集/集群仍全局唯一 (uk_service_name / uk_cluster_name) — 域不是命名空间
--
-- 存量处理 (零回填):
--   domain_id 为可空列, 存量行自动是 NULL = "未归属", 不写任何 UPDATE, 不预置域.
--   没有可靠事实信号能自动归类 (名字/创建时间/create_by 都不可靠, 见 V16 实证),
--   猜错比不猜更糟. prod 存量由目录页的"批量改归属"人工认领.
--
-- 设计原则 (与 V1-V34 一致):
--   1. 无外键约束 (逻辑外键, 删除拦截在业务层)
--   2. NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端 AuditFillHandler 显式填值
--   3. domain_id 用 varchar(20) 对齐 topo_cluster/topo_service.id 列宽 (V32 先例)
-- ============================================================

SET NAMES utf8mb4;

-- ============== 1. topo_domain 业务域 ==============
CREATE TABLE `topo_domain` (
  `id`          varchar(20)  NOT NULL,
  `name`        varchar(64)  NOT NULL                COMMENT '域名 (全局唯一, 域不是命名空间但域名本身唯一便于引用)',
  `description` varchar(255) DEFAULT NULL,
  `version`     int          NOT NULL DEFAULT 1,
  `create_time` datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 由 AuditFillHandler 显式填值)',
  `update_time` datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 由 AuditFillHandler 显式填值)',
  `create_by`   varchar(50)  DEFAULT NULL,
  `update_by`   varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_domain_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务拓扑 - 业务域 (服务集与集群之上的组织维度)';

-- ============== 2. 集群归属 ==============
ALTER TABLE `topo_cluster`
  ADD COLUMN `domain_id` varchar(20) DEFAULT NULL COMMENT '逻辑外键 -> topo_domain.id; 可空 = 未归属; 集群不可跨域' AFTER `env`,
  ADD KEY `idx_domain_id` (`domain_id`);

-- ============== 3. 服务集归属 ==============
ALTER TABLE `topo_service`
  ADD COLUMN `domain_id` varchar(20) DEFAULT NULL COMMENT '逻辑外键 -> topo_domain.id; 可空 = 未归属; 服务集可跨域运行 (实例成员关系不受此列约束)' AFTER `category`,
  ADD KEY `idx_domain_id` (`domain_id`);
