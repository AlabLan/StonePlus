-- ============================================================
-- StonePlus 服务重启 (service restart) — 独立重启域
-- 版本: V39
-- 数据库: MySQL 8.0+ / OceanBase (MySQL 协议)
-- 字符集: utf8mb4
--
-- 用途:
--   服务重启域三表: 重启单 / 批次 (服务集×集群) / 实例行状态机.
--   本域是发版域重启段的独立复刻 (SPEC_RESTART §2): 砍掉制品/落位/备份/回滚,
--   只保留 STOP → START → VERIFY 三阶段 — 用户选服务集与范围, 生成重启单,
--   一键重启. 与发版完全解耦: 不引用制品, 不动远端文件, 不写版本账本.
--
-- 与 release_task 的互斥 (I3-R):
--   同一服务集上重启单与发布单互斥 (双向): 创建/启动时点同时查
--   restart_task 与 release_task 的在途记录, 应用层保证, 不建 DB 唯一键.
--   动机: 同服务集"发版重启中"再叠一张重启单, STOP/START 互相污染
--   (hostConcurrency 放宽后同机时序风险, SPEC_RELEASE_ROLLBACK_V2 §6.3).
--
-- 设计原则 (与 V1-V38 一致):
--   1. 无外键约束, 级联删除在 @Transactional 业务层手工保证
--   2. NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端 AuditFillHandler 显式填值
--   3. process_id 用 varchar(32) 对齐 process_managed.id 列宽 (V7/V31/V36 先例)
--   4. 不写 ENGINE=InnoDB (OceanBase 不认, V36/V35 先例)
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. restart_task 重启单 ==============

DROP TABLE IF EXISTS `restart_task`;
CREATE TABLE `restart_task` (
  `id`                        varchar(20) NOT NULL,
  `service_id`                varchar(20) NOT NULL           COMMENT '逻辑外键 -> topo_service.id',
  `name`                      varchar(128) DEFAULT NULL      COMMENT '重启单名 (缺省回退 "{服务集名} 重启")',
  `scope_type`                varchar(16) NOT NULL           COMMENT 'ALL 服务全量 / CLUSTER 重启单元(可多集群) / CUSTOM 子集',
  `scope_json`                json DEFAULT NULL              COMMENT '{clusterIds[]}|{processIds[]} 冻结范围声明',
  `batch_count`               int NOT NULL DEFAULT 1,
  `verify_probe_count`        int NOT NULL DEFAULT 1         COMMENT 'VERIFY 步骤连续 probe 次数',
  `rolling_interval_seconds`  int NOT NULL DEFAULT 0         COMMENT '批内滚动间隔秒, 合法值 {0,15,30,60,120,300} (应用层校验); 0=批内并行',
  `stop_mode`                 varchar(16) DEFAULT NULL       COMMENT '停止类型 GRACEFUL 优雅 / FORCE 强杀; NULL=跟随系统默认(优雅)',
  `stop_observe_seconds`      int DEFAULT NULL               COMMENT '停止后观察窗秒 0=单轮裁决 / 1-120; NULL=跟随 stone-plus.process.stop-observe-seconds',
  `status`                    varchar(16) NOT NULL DEFAULT 'DRAFT'
                               COMMENT 'DRAFT/RUNNING/SUCCESS/PARTIAL/FAILED/CANCELLED (单段模型: DRAFT --开始重启--> RUNNING --批循环--> 终态)',
  `total_count`               int NOT NULL DEFAULT 0,
  `success_count`             int NOT NULL DEFAULT 0,
  `failed_count`              int NOT NULL DEFAULT 0,
  `skipped_count`             int NOT NULL DEFAULT 0,
  `cancelled_count`           int NOT NULL DEFAULT 0,
  `error_message`             varchar(500) DEFAULT NULL,
  `started_at`                datetime DEFAULT NULL,
  `finished_at`               datetime DEFAULT NULL,
  `duration_ms`               bigint DEFAULT NULL,
  `operator`                  varchar(50) DEFAULT NULL,
  `version`                   int NOT NULL DEFAULT 1,
  `create_time`               datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`               datetime NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`                 varchar(50) DEFAULT NULL,
  `update_by`                 varchar(50) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_service_id` (`service_id`),
  KEY `idx_status` (`status`)
) DEFAULT CHARSET=utf8mb4 COMMENT='重启 - 重启单 (发版重启段独立复刻; 与发布单同服务集互斥)';

-- ============== 2. restart_batch 重启单元批次 ==============

DROP TABLE IF EXISTS `restart_batch`;
CREATE TABLE `restart_batch` (
  `id`          varchar(20) NOT NULL,
  `restart_id`  varchar(20) NOT NULL                  COMMENT '逻辑外键 -> restart_task.id',
  `seq`         int NOT NULL                          COMMENT '批次序号, 从 1 起',
  `name`        varchar(64) DEFAULT NULL              COMMENT '批名 = 集群名 (重启单元自动划分; 「未分组」收留无集群实例)',
  `item_count`  int NOT NULL DEFAULT 0,
  `status`      varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED/SKIPPED',
  `started_at`  datetime DEFAULT NULL,
  `finished_at` datetime DEFAULT NULL,
  `create_time` datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_restart_seq` (`restart_id`, `seq`),
  KEY `idx_restart_status` (`restart_id`, `status`)
) DEFAULT CHARSET=utf8mb4 COMMENT='重启 - 重启单元批次 (服务集×集群自动划分, 单元间并行)';

-- ============== 3. restart_item 实例行状态机 ==============

DROP TABLE IF EXISTS `restart_item`;
CREATE TABLE `restart_item` (
  `id`                 varchar(20) NOT NULL,
  `restart_id`         varchar(20) NOT NULL                COMMENT '逻辑外键 -> restart_task.id',
  `batch_id`           varchar(20) NOT NULL                COMMENT '逻辑外键 -> restart_batch.id',
  `row_num`            int NOT NULL,
  `process_id`         varchar(32) NOT NULL                COMMENT '逻辑外键 -> process_managed.id (V31 锚点)',
  -- ---- 冻结快照 (提交时刻实况; 拓扑/主机后续变化不影响在途单) ----
  `host_id`            varchar(20) NOT NULL,
  `account_id`         varchar(20) NOT NULL,
  `ip`                 varchar(64) NOT NULL,
  `username`           varchar(64) NOT NULL,
  `deploy_path`        varchar(512) NOT NULL,
  `service_id`         varchar(20) NOT NULL,
  `cluster_names_json` json DEFAULT NULL                   COMMENT '提交时所在集群名数组 (审计展示用)',
  -- ---- 状态机 (单段三阶段) ----
  `status`             varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/SKIPPED/CANCELLED',
  `stage`              varchar(16) DEFAULT NULL            COMMENT 'STOP/START/VERIFY (当前阶段)',
  `fail_stage`         varchar(16) DEFAULT NULL,
  `error_category`     varchar(32) DEFAULT NULL            COMMENT '复用 release 域 ReleaseErrorCategory (重启失败面是其子集)',
  `error_message`      varchar(1000) DEFAULT NULL,
  `stage_states_json`  json DEFAULT NULL                   COMMENT '{"STOP":{status,startedAt,finishedAt},...} 逐阶段状态+起止时间 (详情页胶囊链数据源)',
  `command_log`        mediumtext NULL                     COMMENT '命令日志 JSON (行终态一次性写入, ReleaseCommandLog 同构)',
  `duration_ms`        bigint DEFAULT NULL,
  `started_at`         datetime DEFAULT NULL,
  `finished_at`        datetime DEFAULT NULL,
  `create_time`        datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_restart_process` (`restart_id`, `process_id`),
  KEY `idx_batch` (`batch_id`)
) DEFAULT CHARSET=utf8mb4 COMMENT='重启 - 实例行状态机 (快照冻结 + STOP/START/VERIFY 三阶段全景; 无版本链/落位/备份列)';

SET FOREIGN_KEY_CHECKS = 1;
