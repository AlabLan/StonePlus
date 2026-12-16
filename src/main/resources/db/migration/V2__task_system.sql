-- ============================================================
-- StonePlus 通用异步任务系统
-- 版本: V2 (重构: per-op item 表替代通用 task_item)
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 设计原则 (与 V1 一致):
--   1. 无外键约束: 跨数据库兼容, 级联删除由业务层控制
--   2. 无软删除 (deleted 字段): 删除走物理 DELETE (P2.5 90 天清理 cron)
--   3. NOT NULL datetime 列无 DB DEFAULT: 必须由 Java 端 AuditFillHandler 显式填值
--      (杜绝 MySQL session 时区字面量污染 UTC 列)
--   4. 时间列名 create_time / update_time 与全库对齐 (不是 created_at / updated_at)
--   5. DB 列类型 DATETIME (不是 TIMESTAMP): 配合 UtcInstantTypeHandler 写入 UTC 字面量
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 通用异步任务 (op 无关, 管生命周期) ==============

DROP TABLE IF EXISTS `task`;
CREATE TABLE `task` (
  `id`              varchar(20)   NOT NULL                          COMMENT '雪花 ID, 与 BaseEntity.ASSIGN_ID 一致',
  `op_name`         varchar(64)   NOT NULL                          COMMENT 'collectHostInfo / checkSsh / getExpireTime ...',
  `status`          varchar(16)   NOT NULL                          COMMENT 'PENDING / RUNNING / SUCCESS / PARTIAL / FAILED / CANCELLED',
  `config_json`     text          NOT NULL                          COMMENT '注入 @type 字段的 config JSON, 复用 SshOperationConfig 多态反序列化',

  -- 触发元数据
  `trigger_type`    varchar(16)   NOT NULL                          COMMENT 'MANUAL / EVENT',
  `trigger_reason`  varchar(48)   DEFAULT NULL                      COMMENT '触发原因 (TaskTriggerReason.code())',
  `operator`        varchar(50)   DEFAULT NULL                      COMMENT 'yanglf / system:event / system:quartz ...',

  -- 进度
  `total_count`     int           NOT NULL DEFAULT 0,
  `success_count`   int           NOT NULL DEFAULT 0,
  `failed_count`    int           NOT NULL DEFAULT 0,
  `skipped_count`   int           NOT NULL DEFAULT 0,

  -- 重试 / 配置覆盖
  `retry_count`     int           NOT NULL DEFAULT 0                COMMENT '已重试次数, 每次 retry 接口 +1',
  `max_retry`       int           NOT NULL DEFAULT 0                COMMENT '最大重试次数, 0=不允许重试',
  `timeout_sec`     int           DEFAULT NULL                      COMMENT '任务级超时 (覆盖 op 默认 5 分钟)',

  -- 错误信息
  `error_message`   text          DEFAULT NULL,

  -- 时间字段 (UTC, 由 UtcInstantTypeHandler 写入; 严禁 MySQL NOW() 兜底).
  `started_at`      datetime      DEFAULT NULL                      COMMENT '任务开始执行时刻 (UTC)',
  `finished_at`     datetime      DEFAULT NULL                      COMMENT '任务结束时刻 (UTC)',
  `create_time`     datetime      NOT NULL                          COMMENT '由 AuditFillHandler 自动填 (UTC)',

  PRIMARY KEY (`id`),
  KEY `idx_status_op` (`status`, `op_name`),
  KEY `idx_status_created` (`status`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通用异步任务';

-- ============== 账号检查类 op 子项 (checkSsh / getExpireTime 共用) ==============

DROP TABLE IF EXISTS `account_check_item`;
CREATE TABLE `account_check_item` (
  `id`              varchar(20)   NOT NULL,
  `task_id`         varchar(20)   NOT NULL                          COMMENT '逻辑外键 -> task.id',
  `account_id`      varchar(20)   NOT NULL                          COMMENT '账号 ID (反查主键)',
  `host_id`         varchar(20)   DEFAULT NULL                      COMMENT '所属主机 ID',
  `ip`              varchar(45)   NOT NULL,
  `username`        varchar(64)   NOT NULL,
  `port`            int           NOT NULL DEFAULT 22,

  -- 结果
  `success`         boolean       NOT NULL,
  `category`        varchar(32)   DEFAULT NULL                      COMMENT 'FailureCategory (失败时)',
  `error_message`   text          DEFAULT NULL,

  -- op 结果数据 (成功时, 按 op_name 语义解读)
  `result_data`     json          DEFAULT NULL                      COMMENT '如 {"expireTime":"2026-09-13T00:00:00Z"}',

  -- 命令日志 (捆绑)
  `command_log`     json          DEFAULT NULL                      COMMENT '命令 I/O 数组, 见 SPEC §4',

  -- 计时
  `elapsed_ms`      bigint        DEFAULT NULL,
  `started_at`      datetime      DEFAULT NULL,
  `finished_at`     datetime      DEFAULT NULL,
  `create_time`     datetime      NOT NULL                          COMMENT '由 Java 端显式填值 (batchInsert 不触发 AuditFillHandler)',

  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_account` (`account_id`, `create_time` DESC),
  KEY `idx_host` (`host_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号检查类 op 子项 (checkSsh / getExpireTime)';

-- ============== 主机采集类 op 子项 (collectHostInfo) ==============

DROP TABLE IF EXISTS `host_collect_item`;
CREATE TABLE `host_collect_item` (
  `id`              varchar(20)   NOT NULL,
  `task_id`         varchar(20)   NOT NULL                          COMMENT '逻辑外键 -> task.id',
  `host_id`         varchar(20)   NOT NULL                          COMMENT '主机 ID (反查主键)',
  `ip`              varchar(45)   NOT NULL,
  `used_account_id` varchar(20)   DEFAULT NULL                      COMMENT '实际使用的 SSH 账号',

  -- 结果
  `success`         boolean       NOT NULL,
  `category`        varchar(32)   DEFAULT NULL,
  `error_message`   text          DEFAULT NULL,
  `result_data`     json          DEFAULT NULL                      COMMENT '如 {"tier2Note":"..."}',

  -- 命令日志
  `command_log`     json          DEFAULT NULL,

  -- 计时
  `elapsed_ms`      bigint        DEFAULT NULL,
  `started_at`      datetime      DEFAULT NULL,
  `finished_at`     datetime      DEFAULT NULL,
  `create_time`     datetime      NOT NULL                          COMMENT '由 Java 端显式填值',

  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_host` (`host_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主机采集类 op 子项 (collectHostInfo)';

-- ============== 清理旧表 ==============
DROP TABLE IF EXISTS `task_item`;

SET FOREIGN_KEY_CHECKS = 1;
