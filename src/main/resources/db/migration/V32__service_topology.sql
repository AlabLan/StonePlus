-- ============================================================
-- StonePlus 服务拓扑 (service topology)
-- 版本: V32
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   对纳管实例 (process_managed) 做逻辑组织: 集群 (N 个) × 逻辑服务 (X 类) 的
--   XY 矩阵, 交汇点的实例集合即未来的发版目标 (发布单元 = 服务 × 集群).
--   拓扑不发明"实例" —— 实例锚点复用 V31 不可变三元组 (host, account, deploy_path),
--   topo_instance 只是"这个部署路径跑的是哪个逻辑服务"的归属关系.
--
-- 内容:
--   1. topo_cluster            集群
--   2. topo_service            逻辑服务 (服务类别, 与 process_managed.name 的逐实例名是两层概念)
--   3. topo_instance           实例归属绑定 (service × process, uk_process_id 全局唯一)
--   4. topo_instance_cluster   实例-集群成员关系 (N:M, 共享中间件可挂多集群)
--
-- 关键不变量 (DB uk 承载, 不靠应用层自觉):
--   - uk_process_id: 一个部署路径只归属一个逻辑服务 (uk 全局兜底)
--   - uk_instance_cluster: 同实例同集群成员关系唯一
--   - 机器复用无需处理: 一台机多 (account, deploy_path) = 多 process 行 = 多实例
--
-- 设计原则 (与 V1-V31 一致):
--   1. 无外键约束, 级联删除在 @Transactional 业务层手工保证
--      (集群删 → 先清成员; 服务删 → 先解绑实例; process 删 → 拦截或静默清绑定)
--   2. NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端 AuditFillHandler 显式填值
--   3. process_id 用 varchar(32) 对齐 process_managed.id 列宽 (V7/V31 先例)
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. topo_cluster 集群表 ==============

DROP TABLE IF EXISTS `topo_cluster`;
CREATE TABLE `topo_cluster` (
  `id`          varchar(20)  NOT NULL,
  `name`        varchar(64)  NOT NULL,
  `env`         varchar(16)  DEFAULT NULL                COMMENT '环境 (PROD/TEST/DEV/UAT/OTHER), 可空',
  `description` varchar(255) DEFAULT NULL,
  `version`     int          NOT NULL DEFAULT 1,
  `create_time` datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time` datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`   varchar(50)  DEFAULT NULL,
  `update_by`   varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cluster_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务拓扑 - 集群';

-- ============== 2. topo_service 逻辑服务表 ==============

DROP TABLE IF EXISTS `topo_service`;
CREATE TABLE `topo_service` (
  `id`          varchar(20)  NOT NULL,
  `name`        varchar(64)  NOT NULL,
  `category`    varchar(16)  NOT NULL DEFAULT 'APP'   COMMENT '服务类别 (APP/PROXY/DB/CACHE/MQ/OTHER)',
  `description` varchar(255) DEFAULT NULL,
  `version`     int          NOT NULL DEFAULT 1,
  `create_time` datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time` datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`   varchar(50)  DEFAULT NULL,
  `update_by`   varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_service_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务拓扑 - 逻辑服务';

-- ============== 3. topo_instance 实例归属绑定表 ==============

DROP TABLE IF EXISTS `topo_instance`;
CREATE TABLE `topo_instance` (
  `id`          varchar(20)  NOT NULL,
  `service_id`  varchar(20)  NOT NULL                COMMENT '逻辑外键 -> topo_service.id',
  `process_id`  varchar(32)  NOT NULL                COMMENT '逻辑外键 -> process_managed.id; uk 全局唯一 = 一个部署路径只归属一个逻辑服务',
  `status`      varchar(16)  NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED 正常 / DISABLED 冻结 (发版目标枚举时排除, P2 消费)',
  `remark`      varchar(255) DEFAULT NULL,
  `version`     int          NOT NULL DEFAULT 1,
  `create_time` datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time` datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`   varchar(50)  DEFAULT NULL,
  `update_by`   varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_id` (`process_id`),
  KEY `idx_service_id` (`service_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务拓扑 - 实例归属绑定 (process -> 逻辑服务)';

-- ============== 4. topo_instance_cluster 实例-集群成员关系表 ==============

DROP TABLE IF EXISTS `topo_instance_cluster`;
CREATE TABLE `topo_instance_cluster` (
  `id`          varchar(20)  NOT NULL,
  `instance_id` varchar(20)  NOT NULL                COMMENT '逻辑外键 -> topo_instance.id',
  `cluster_id`  varchar(20)  NOT NULL                COMMENT '逻辑外键 -> topo_cluster.id',
  `create_time` datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_instance_cluster` (`instance_id`, `cluster_id`),
  KEY `idx_cluster_id` (`cluster_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务拓扑 - 实例在集群中的成员关系 (N:M, 共享中间件可挂多集群)';

SET FOREIGN_KEY_CHECKS = 1;
