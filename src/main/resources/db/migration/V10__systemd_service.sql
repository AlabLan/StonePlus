-- ============================================================
-- StonePlus systemd 服务纳管 (systemd_service / systemd_op_item / systemd_label_relation) 表
-- 版本: V10
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   引入 systemd 服务纳管子系统 — 与 process_managed (特征匹配纳管) 并行的
--   独立业务域: 录入 主机+账号+unit 名, 通过解析 `systemctl show` 输出获得
--   服务状态, 支持 启停/重启/状态同步 四个 op (systemdStart / systemdStop /
--   systemdRestart / systemdStatusSync). systemd 本身是权威真相源, 无需特征匹配.
--
-- 内容:
--   1. systemd_service 主表 (17 业务字段 + 5 审计字段 + 4 索引)
--   2. systemd_op_item 子项表 (与 process_op_item 同模式, process_id -> service_id)
--   3. systemd_label_relation 关联表 (标签定义共用 process_label, 关系表独立)
--
-- 设计原则 (与 V1-V9 一致):
--   1. 无外键约束 (业务表), 级联删除在 @Transactional 业务层手工保证
--      (host 删 / account 删 → 业务层清 systemd_service; service 删 → 清关联)
--   2. 所有 NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端
--      AuditFillHandler / UtcInstantTypeHandler 显式填值
--   3. 业务态与正交字段分离: service_state 是状态机 (6 态),
--      load_state / unit_file_state / sub_state 是 systemctl 原值快照 (不进状态机)
--   4. entry_mode 记录纳管入口 (镜像 process_managed.entry_mode):
--      EXISTING   = 纳管远端已有 unit (纳管即触发一次探活, 直接落真实态)
--      TO_INSTALL = 先录入后装服务 (纳管落 UNKNOWN, 仅可探活; 装好后探活转真实态)
--   5. 同步结果与业务态正交: 探测/命令失败不改 service_state (保"下次同步自愈"语义),
--      但写 last_sync_success=false + last_sync_error, 让用户在前端可感知失败原因
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. systemd_service 主表 ==============

DROP TABLE IF EXISTS `systemd_service`;
CREATE TABLE `systemd_service` (
  `id`                     varchar(32)   NOT NULL                            COMMENT '雪花 ID',
  `host_id`                varchar(20)   NOT NULL                            COMMENT '逻辑外键 -> host.id',
  `account_id`             varchar(20)   NOT NULL                            COMMENT '逻辑外键 -> host_account.id (SSH 执行账号)',
  `unit_name`              varchar(255)  NOT NULL                            COMMENT 'systemd unit 名 (同 host 下唯一; 校验 ^[A-Za-z0-9@:_.-]+$, 通过后不 shellQuote)',
  `entry_mode`             varchar(16)   NOT NULL                            COMMENT '纳管入口: EXISTING (纳管远端已有 unit) / TO_INSTALL (先录入, 后装服务)',
  `description`            varchar(255)  DEFAULT NULL                        COMMENT 'systemctl show 的 Description 快照',
  `service_state`          varchar(16)   NOT NULL                            COMMENT 'UNKNOWN / RUNNING / STOPPED / FAILED / TRANSIENT / UNTRACKED (追踪丢失)',
  `load_state`             varchar(32)   DEFAULT NULL                        COMMENT 'LoadState 原值 (loaded / not-found / masked / error)',
  `unit_file_state`        varchar(32)   DEFAULT NULL                        COMMENT 'UnitFileState 原值 (enabled / disabled / masked / static)',
  `sub_state`              varchar(32)   DEFAULT NULL                        COMMENT 'SubState 原值 (running / dead / failed / activating ...)',
  `main_pid`               int           DEFAULT NULL                        COMMENT 'MainPID 快照 (0 落 NULL; 停止后清空)',
  `last_change_code`       varchar(32)   DEFAULT NULL                        COMMENT '最近一次变更 code (START_OK / STOP_OK / SYNC_OK / *_CMD_FAILED 等)',
  `last_change_message`    varchar(255)  DEFAULT NULL                        COMMENT '最近一次变更 message',
  `last_sync_at`           datetime      DEFAULT NULL                        COMMENT '最近一次成功探测时间 UTC (失败不刷新, 保留上次成功时刻)',
  `last_sync_success`      boolean       DEFAULT NULL                        COMMENT '最近一次同步是否成功 (NULL = 从未同步过); 失败不改 service_state, 仅此处标记供前端告警',
  `last_sync_error`        varchar(255)  DEFAULT NULL                        COMMENT '最近一次同步失败原因 (SSH 连不上 / systemctl 报错等, 用户可感知)',
  `version`                int           NOT NULL DEFAULT 1                  COMMENT '乐观锁 (BaseEntity.version)',
  `create_time`            datetime      NOT NULL                            COMMENT '创建时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`            datetime      NOT NULL                            COMMENT '最近更新时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`              varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 填当前用户',
  `update_by`              varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 填当前用户',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_host_unit` (`host_id`, `unit_name`)                         COMMENT '同主机下 unit 唯一, 防重复纳管',
  KEY `idx_host_id` (`host_id`),
  KEY `idx_account_id` (`account_id`),
  KEY `idx_service_state` (`service_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='systemd 服务纳管 (6 业务态 + systemctl 快照 + 同步结果)';

-- ============== 2. systemd_op_item 子项表 (照 process_op_item 模式) ==============

DROP TABLE IF EXISTS `systemd_op_item`;
CREATE TABLE `systemd_op_item` (
  `id`            varchar(32)   NOT NULL                            COMMENT '雪花 ID',
  `task_id`       varchar(32)   NOT NULL                            COMMENT '逻辑外键 -> task.id',
  `op_name`       varchar(32)   NOT NULL                            COMMENT 'systemdStart / systemdStop / systemdRestart / systemdStatusSync',
  `service_id`    varchar(32)   NOT NULL                            COMMENT '逻辑外键 -> systemd_service.id (反查)',
  `host_id`       varchar(32)   DEFAULT NULL                        COMMENT '主机 ID',
  `ip`            varchar(45)   NOT NULL                            COMMENT '主机 IP',
  `username`      varchar(64)   NOT NULL                            COMMENT 'SSH 执行账号',

  -- 结果
  `success`       boolean       NOT NULL                            COMMENT 'task 最终是否成功',
  `category`      varchar(32)   DEFAULT NULL                        COMMENT 'FailureCategory.name()',
  `error_message` text          DEFAULT NULL                        COMMENT '失败原因',
  `result_data`   json          DEFAULT NULL                        COMMENT '业务结果 (code / snapshot 等)',
  `command_log`   json          DEFAULT NULL                        COMMENT '执行的命令数组 (CommandRecord: 序号/命令/exit/stdout/stderr/耗时)',

  -- 计时
  `elapsed_ms`    bigint        DEFAULT NULL,
  `started_at`    datetime      DEFAULT NULL,
  `finished_at`   datetime      DEFAULT NULL,
  `create_time`   datetime      NOT NULL                            COMMENT '由 Java 端显式填值 (UTC)',

  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_service` (`service_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='systemd 服务纳管 op 子项 (systemdStart/Stop/Restart/StatusSync)';

-- ============== 3. systemd_label_relation 关联表 (标签定义共用 process_label) ==============

DROP TABLE IF EXISTS `systemd_label_relation`;
CREATE TABLE `systemd_label_relation` (
  `id`            varchar(20)  NOT NULL,
  `service_id`    varchar(32)  NOT NULL                COMMENT '逻辑外键 -> systemd_service.id',
  `label_id`      varchar(20)  NOT NULL                COMMENT '逻辑外键 -> process_label.id (标签定义共用服务标签体系)',
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_service_label` (`service_id`, `label_id`),
  KEY `idx_label_id` (`label_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='systemd 服务-标签关联 (标签定义共用 process_label)';

SET FOREIGN_KEY_CHECKS = 1;
