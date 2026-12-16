-- =====================================================================
-- V21: 通用服务纳管批量导入 (一期: 导入建草稿)
--
-- 两张表镜像 account_import_task / account_import_row 结构 (V1):
--   * task 表跟踪一次上传的整体进度与计数, 行表逐行记录结果;
--   * 均为 CreateOnlyBaseEntity (id + create_time), task 状态/计数走
--     自定义 mapper SQL 更新 (无乐观锁需求, 与账号导入同款).
--
-- 与账号导入的差异 (刻意不同, 不要"对齐"回去):
--   * 行状态集无 OVERWRITTEN — 同主机同名服务一律 SKIPPED 不覆盖;
--   * 新增 warning_message — "创建成功但有话要说" (标签自动创建 /
--     标签绑定失败降级等), 避免成功掩掉说明;
--   * auto_match / bind_task_id 为二期「批量特征匹配+绑定 (task 系统)」
--     预留列: 一期建列避免二次迁移, 一期 auto_match 恒 0 / bind_task_id 恒 NULL.
-- =====================================================================

DROP TABLE IF EXISTS `process_import_task`;
CREATE TABLE `process_import_task` (
  `id`             varchar(20)  NOT NULL,
  `status`         varchar(16)  NOT NULL DEFAULT 'PENDING'  COMMENT 'PENDING/PROCESSING/SUCCESS/FAILED/PARTIAL',
  `total_rows`     int          NOT NULL,
  `success_count`  int          NOT NULL DEFAULT 0          COMMENT '创建成功的行',
  `skip_count`     int          NOT NULL DEFAULT 0          COMMENT 'SKIPPED 行 (同名已存在 / 表内重复)',
  `fail_count`     int          NOT NULL DEFAULT 0          COMMENT '失败行',
  `auto_match`     tinyint(1)   NOT NULL DEFAULT 0          COMMENT '是否自动特征匹配与绑定 (二期消费, 一期恒 0)',
  `file_name`      varchar(255) DEFAULT NULL,
  `operator`       varchar(50)  DEFAULT NULL,
  `create_time`    datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `finished_at`    datetime     DEFAULT NULL                COMMENT '任务完成时刻, UTC 时间字面量 (NULL=未完成, 由 Java 端 UtcInstantTypeHandler 写入)',
  PRIMARY KEY (`id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务纳管批量导入任务';

DROP TABLE IF EXISTS `process_import_row`;
CREATE TABLE `process_import_row` (
  `id`              varchar(20)  NOT NULL,
  `task_id`         varchar(20)  NOT NULL                  COMMENT '逻辑外键 -> process_import_task.id',
  `row_num`         int          NOT NULL,
  `ip`              varchar(50)  DEFAULT NULL,
  `username`        varchar(50)  DEFAULT NULL,
  `service_name`    varchar(128) DEFAULT NULL,
  `entry_mode`      varchar(16)  DEFAULT NULL              COMMENT 'RUNNING/PENDING (解析后的入口模式)',
  `status`          varchar(16)  NOT NULL                  COMMENT 'SUCCESS / SKIPPED / FAILED',
  `error_message`   varchar(500) DEFAULT NULL              COMMENT '失败原因 (含下一步指引)',
  `warning_message` varchar(500) DEFAULT NULL              COMMENT '创建成功但有说明 (标签自动创建 / 绑定失败降级等)',
  `host_id`         varchar(20)  DEFAULT NULL              COMMENT '按 IP 解析到的 host.id',
  `account_id`      varchar(20)  DEFAULT NULL              COMMENT '按 ip+username 解析到的 host_account.id',
  `process_id`      varchar(20)  DEFAULT NULL              COMMENT '成功后回填 process_managed.id',
  `bind_task_id`    varchar(20)  DEFAULT NULL              COMMENT '自动绑定任务 task.id (二期写入, 一期恒 NULL)',
  `auto_match`      tinyint(1)   NOT NULL DEFAULT 0        COMMENT '该行是否参与自动匹配 (二期写入, 一期恒 0)',
  `create_time`     datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_task_id` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务纳管批量导入每行结果';
