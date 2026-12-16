-- ============================================================
-- StonePlus 服务标签体系 (process_label)
-- 版本: V9
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   为服务纳管 (process_managed) 提供独立标签体系
--   (2026-08-28 决策: 独立表镜像 host_label / account_label 模式, 不复用, 互不影响)
--
-- 内容:
--   1. process_label 业务表 (镜像 host_label: id/name/desc/color/version/审计)
--   2. process_label_relation 关联表 (镜像 host_label_relation, 建表即含唯一索引)
--
-- 设计原则 (与 V1-V8 一致):
--   1. 无外键约束 (业务表), 级联删除在 @Transactional 业务层手工保证
--      (process 删 → 业务层清 process_label_relation; label 删 → 业务层清关联)
--   2. 关系表唯一索引 DB 层兜底, Java 侧 .distinct() 去重是双保险
--   3. 所有 NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端
--      AuditFillHandler / UtcInstantTypeHandler 显式填值
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. process_label 服务标签表 (镜像 host_label) ==============

DROP TABLE IF EXISTS `process_label`;
CREATE TABLE `process_label` (
  `id`            varchar(20)  NOT NULL,
  `label_name`    varchar(50)  NOT NULL,
  `label_desc`    varchar(200) DEFAULT NULL,
  `color`         varchar(20)  DEFAULT NULL,
  `version`       int          NOT NULL DEFAULT 1,
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`   datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`     varchar(50)  DEFAULT NULL,
  `update_by`     varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_label_name` (`label_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务标签';

-- ============== 2. process_label_relation 服务-标签关联表 (镜像 host_label_relation, 含唯一索引) ==============

DROP TABLE IF EXISTS `process_label_relation`;
CREATE TABLE `process_label_relation` (
  `id`            varchar(20)  NOT NULL,
  `process_id`    varchar(32)  NOT NULL                COMMENT '逻辑外键 -> process_managed.id',
  `label_id`      varchar(20)  NOT NULL                COMMENT '逻辑外键 -> process_label.id',
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_label_rel` (`process_id`, `label_id`),
  KEY `idx_label_id` (`label_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务-标签关联';

SET FOREIGN_KEY_CHECKS = 1;
