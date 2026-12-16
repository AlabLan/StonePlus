-- ============================================================
-- StonePlus 进程纳管 (process_managed) 表
-- 版本: V7
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   引入远端主机进程纳管子系统 (SPEC_PROCESS_MANAGEMENT.md §2):
--   用 5 个业务态 (DRAFT / READY / ACTIVE / STOPPED / FAILED)
--   + 1 个特征匹配算法 + 1 张主表, 覆盖所有远端进程纳管场景
--   (Java / Tomcat / 任何二进制 / 自定义 shell 脚本).
--
-- 内容:
--   process_managed 主表 (26 字段):
--     - 17 业务字段 (host_id / account_id / name / entry_mode /
--       deploy_path / exec_start / exec_stop / match_patterns /
--       business_state / main_pid / process_user / process_cwd /
--       process_start_time / pinned_cmdline / last_match_count /
--       last_change_code / last_change_message / last_restart_at /
--       last_restart_count)
--     - 5 审计字段 (version / create_time / update_time / create_by / update_by)
--     - 4 索引 (host_id / account_id / business_state / name 唯一)
--
-- 设计原则 (与 V1-V6 一致):
--   1. 无外键约束 (业务表), 级联删除在 @Transactional 业务层手工保证
--   2. 所有 NOT NULL datetime 列不设 DB DEFAULT, 杜绝 MySQL 服务端
--      CURRENT_TIMESTAMP 用 session 时区污染 UTC 列 — 强制 Java 端
--      AuditFillHandler / UtcInstantTypeHandler 显式填值
--   3. JSON 列 (match_patterns) 由 Java 端用 JsonUtils 序列化, 不在 DB 层做 JSON 校验
--   4. deploy_path CRUD 层校验无空格/特殊字符, 启动时不再 shellQuote
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== process_managed 主表 ==============

DROP TABLE IF EXISTS `process_managed`;
CREATE TABLE `process_managed` (
  `id`                     varchar(32)   NOT NULL                            COMMENT '雪花 ID',
  `host_id`                varchar(20)   NOT NULL                            COMMENT '逻辑外键 -> host.id',
  `account_id`             varchar(20)   NOT NULL                            COMMENT '逻辑外键 -> host_account.id',
  `name`                   varchar(128)  NOT NULL                            COMMENT '纳管服务名 (同 host 下唯一, 用于 UI 展示)',
  `entry_mode`             varchar(16)   NOT NULL                            COMMENT 'running / pending, 仅记录用户创建入口, 不影响状态机',
  `deploy_path`            varchar(512)  NOT NULL                            COMMENT '部署目录 (CRUD 层校验无空格/特殊字符, 启动时不再 shellQuote)',
  `exec_start`             text          DEFAULT NULL                        COMMENT '启动命令 (entry_mode=pending 时必填)',
  `exec_stop`              text          DEFAULT NULL                        COMMENT '停止命令 (支持 <MAIN_PID> 占位符, 可空 = 框架默认 SIGTERM -> SIGKILL)',
  `match_patterns`         json          NOT NULL                            COMMENT '特征数组, 链式 grep, AND 关系; 仅 match_patterns 参与匹配, deploy_path 不作为隐式特征',
  `business_state`         varchar(16)   NOT NULL                            COMMENT 'DRAFT / READY / ACTIVE / STOPPED / FAILED',
  `main_pid`               int           DEFAULT NULL                        COMMENT '当前绑定的主进程 PID (仅 ACTIVE 时有值, READY 阶段候选=1 但未 confirm-bind 也为 NULL)',
  `process_user`           varchar(64)   DEFAULT NULL                        COMMENT '进程用户 (v2 探活身份比对; v1 只记录不消费)',
  `process_cwd`            varchar(512)  DEFAULT NULL                        COMMENT '进程工作目录 (v2 探活身份比对; v1 只记录不消费)',
  `process_start_time`     datetime      DEFAULT NULL                        COMMENT '进程启动时间 UTC (v2 探活身份比对; v1 只记录不消费)',
  `pinned_cmdline`         text          DEFAULT NULL                        COMMENT '完整命令行 (v2 审计; v1 只记录不消费)',
  `last_match_count`       int           DEFAULT NULL                        COMMENT '最近一次特征匹配候选数 (审计)',
  `last_change_code`       varchar(32)   DEFAULT NULL                        COMMENT '最近一次状态变更 code (START_* / BIND_* / STOPPED_* / PROCESS_DIED 等 13 种)',
  `last_change_message`    varchar(255)  DEFAULT NULL                        COMMENT '最近一次状态变更 message',
  `last_restart_at`        datetime      DEFAULT NULL                        COMMENT '最近 PID 重绑时间 UTC (v2 填充; v1 NULL)',
  `last_restart_count`     int           NOT NULL DEFAULT 0                  COMMENT '重启次数 (v2 填充; v1 始终 0)',
  `version`                int           NOT NULL DEFAULT 1                  COMMENT '乐观锁 (BaseEntity.version)',
  `create_time`            datetime      NOT NULL                            COMMENT '创建时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`            datetime      NOT NULL                            COMMENT '最近更新时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`              varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 恒填 system',
  `update_by`              varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 恒填 system',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_host_name` (`host_id`, `name`)                              COMMENT '同主机下纳管服务名唯一, 防用户重复建同名纳管',
  KEY `idx_host_id` (`host_id`),
  KEY `idx_account_id` (`account_id`),
  KEY `idx_business_state` (`business_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='远端进程纳管 (5 业务态 + 1 特征匹配算法)';

SET FOREIGN_KEY_CHECKS = 1;