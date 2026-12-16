-- ============================================================
-- StonePlus 进程纳管 op 子项 (process_op_item) 表
-- 版本: V8
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   processStart / processStop / processRestart 三个 op 的 per-task 执行记录,
--   与 host_collect_item / account_check_item 同模式 — 让任务详情能像其他 ops
--   一样展示"发起的命令 + 执行结果" (SPEC §6.3: 复用 task 框架, 用户可见命令记录).
--
-- 设计原则 (与 V1-V7 一致):
--   1. 无外键约束, 级联删除在业务层处理 (task 删除 → 子项由保留策略管理, v1 不删)
--   2. create_time 由 Java 端 AuditFillHandler 显式填值, 无 DB DEFAULT
--   3. command_log JSON 由 Java 端序列化 (CommandRecord 数组)
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS `process_op_item`;
CREATE TABLE `process_op_item` (
  `id`            varchar(32)   NOT NULL                            COMMENT '雪花 ID',
  `task_id`       varchar(32)   NOT NULL                            COMMENT '逻辑外键 -> task.id',
  `op_name`       varchar(32)   NOT NULL                            COMMENT 'processStart / processStop / processRestart',
  `process_id`    varchar(32)   NOT NULL                            COMMENT '逻辑外键 -> process_managed.id (反查)',
  `host_id`       varchar(32)   DEFAULT NULL                        COMMENT '主机 ID',
  `ip`            varchar(45)   NOT NULL                            COMMENT '主机 IP',
  `username`      varchar(64)   NOT NULL                            COMMENT 'SSH 执行账号',

  -- 结果
  `success`       boolean       NOT NULL                            COMMENT 'task 最终是否成功',
  `category`      varchar(32)   DEFAULT NULL                        COMMENT 'FailureCategory.name()',
  `error_message` text          DEFAULT NULL                        COMMENT '失败原因',
  `result_data`   json          DEFAULT NULL                        COMMENT '业务结果 (matchCount / code / pid 等)',
  `command_log`   json          DEFAULT NULL                        COMMENT '执行的命令数组 (CommandRecord: 序号/命令/exit/stdout/stderr/耗时)',

  -- 计时
  `elapsed_ms`    bigint        DEFAULT NULL,
  `started_at`    datetime      DEFAULT NULL,
  `finished_at`   datetime      DEFAULT NULL,
  `create_time`   datetime      NOT NULL                            COMMENT '由 Java 端显式填值 (UTC)',

  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_process` (`process_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='进程纳管 op 子项 (processStart/Stop/Restart)';

SET FOREIGN_KEY_CHECKS = 1;
