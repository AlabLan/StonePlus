-- ============================================================
-- StonePlus SSH账号标签体系 + 主机标签关系唯一索引
-- 版本: V6
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   1. 新建 account_label / account_label_relation 两张表,
--      为 SSH账号 (host_account) 提供独立标签体系
--      (2026-08-20 决策: 独立表镜像 host_label 模式, 不复用 host_label, 互不影响)
--   2. host_label_relation 补 (host_id, label_id) 唯一索引 (先清重复行, 保留每组最小 id)
--
-- 内容:
--   1. account_label 业务表 (镜像 host_label: id/name/desc/color/version/审计)
--   2. account_label_relation 关联表 (镜像 host_label_relation, 建表即含唯一索引)
--   3. host_label_relation 去重 + ADD UNIQUE KEY
--
-- 设计原则 (与 V1-V5 一致):
--   1. 无外键约束 (业务表), 级联删除在 @Transactional 业务层手工保证
--   2. 关系表唯一索引 DB 层兜底, Java 侧 .distinct() 去重是双保险
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. account_label 账号标签表 (镜像 host_label) ==============

DROP TABLE IF EXISTS `account_label`;
CREATE TABLE `account_label` (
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SSH账号标签';

-- ============== 2. account_label_relation 账号-标签关联表 (镜像 host_label_relation, 含唯一索引) ==============

DROP TABLE IF EXISTS `account_label_relation`;
CREATE TABLE `account_label_relation` (
  `id`            varchar(20)  NOT NULL,
  `account_id`    varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host_account.id',
  `label_id`      varchar(20)  NOT NULL                COMMENT '逻辑外键 -> account_label.id',
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_account_label_rel` (`account_id`, `label_id`),
  KEY `idx_label_id` (`label_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SSH账号-标签关联';

-- ============== 3. host_label_relation 补唯一索引 (先清重复行, 保留每组最小 id) ==============
-- 雪花 id 是等长纯数字字符串, 字符串比较等价数值比较, 保留最小 id 行

DELETE r1 FROM host_label_relation r1
INNER JOIN host_label_relation r2
  ON r1.host_id = r2.host_id AND r1.label_id = r2.label_id AND r1.id > r2.id;

ALTER TABLE `host_label_relation`
  ADD UNIQUE KEY `uk_host_label_rel` (`host_id`, `label_id`);

SET FOREIGN_KEY_CHECKS = 1;
