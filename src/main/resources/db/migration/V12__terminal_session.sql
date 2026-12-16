-- ============================================================
-- StonePlus WebShell: 终端会话审计
-- 版本: V12
-- 数据库: MySQL 8.0+
--
-- 用途:
--   记录每一次浏览器终端会话的"谁、何时、连了哪台机器的哪个账号、持续多久、
--   怎么结束的", 以及该会话内执行过的命令.
--
-- 设计取舍 (重要):
--   1. 【记命令, 不记输出, 不做录像回放】
--      输出不记的理由是硬的:
--        - 量不可控 — 一次 `tail -f` 或 `cat` 大文件就是几十 MB
--        - 不可用 — PTY 输出里全是 ANSI 转义与光标定位序列, 脱离终端看是乱码
--      只记元数据则等于没有审计: "张三在 9/2 01:40 连了 10.0.0.5" 无法回答
--      出事后真正要问的"他到底执行了什么". 命令是二者的平衡点.
--
--   2. 【命令单独一张表, 而不是塞进主表的 JSON 列】
--      会话与命令是 1:N, 且命令行数不可控; 单独建表才能支撑
--      "按命令内容检索 / 按会话分页查看" 这两个核心排障场景,
--      也避免主表被大 JSON 列撑胖影响列表查询.
--
--   3. 【ended_at IS NULL = 会话进行中】
--      不额外设 status 列 — 单一事实来源, 避免出现
--      "status=RUNNING 但 ended_at 有值" 这类不一致状态.
--      idx_running 索引让"查出所有进行中的会话"走索引而非全表扫描.
--
--   4. 【用户与主机信息做冗余快照】
--      username / ssh_username / user_role 都是当时值:
--      用户改名、账号删除后, 历史审计记录仍要能还原现场.
--
--   5. 【无外键 / 无 DEFAULT (审计字段)】
--      与 V1 起的设计原则一致: 逻辑外键由业务层维护, 级联清理手写;
--      create_time / update_time 无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填 UTC.
-- ============================================================

SET NAMES utf8mb4;

-- ============== 终端会话主表 ==============

DROP TABLE IF EXISTS `terminal_session`;
CREATE TABLE `terminal_session` (
  `id`                varchar(20)  NOT NULL,

  -- ===== 操作者 (快照) =====
  `user_id`           varchar(20)  NOT NULL                COMMENT '逻辑外键 -> user.id',
  `username`          varchar(50)  NOT NULL                COMMENT '冗余登录名快照, 用户改名不影响历史记录',
  `user_role`         varchar(16)  NOT NULL                COMMENT '当时的角色快照 (见 UserRole), 用于回溯权限变更',
  `client_ip`         varchar(50)  DEFAULT NULL            COMMENT '发起端 IP',

  -- ===== 目标 (快照) =====
  `host_id`           varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host.id',
  `host_ip`           varchar(50)  NOT NULL                COMMENT '冗余 host.ip 快照',
  `ssh_port`          int          NOT NULL                COMMENT 'SSH 端口快照',
  `host_account_id`   varchar(20)  DEFAULT NULL            COMMENT '逻辑外键 -> host_account.id; NULL=账号已被删除',
  `ssh_username`      varchar(50)  NOT NULL                COMMENT 'SSH 登录用户名快照',

  -- ===== 时间 =====
  `started_at`        datetime     NOT NULL                COMMENT '会话建立时刻 (UTC)',
  `ended_at`          datetime     DEFAULT NULL            COMMENT '会话结束时刻 (UTC); NULL=进行中',
  `duration_ms`       bigint       DEFAULT NULL            COMMENT '存活时长 (毫秒), 结束时回填',

  -- ===== 结果 =====
  `command_count`     int          NOT NULL DEFAULT 0      COMMENT '该会话记录的命令条数 (结束时回填, 列表页直接展示)',
  `end_reason`        varchar(32)  DEFAULT NULL            COMMENT '结束原因 (见 CloseReason): CLIENT_CLOSE/IDLE_TIMEOUT/MAX_LIFETIME/REMOTE_EOF/CONNECT_FAILED/IO_ERROR/SERVER_SHUTDOWN/SERVER_CRASH/BACKPRESSURE; NULL=进行中; SERVER_CRASH 由启动时 TerminalSessionStartupCleaner 批量补记 (kill -9 遗留)',
  `version`           int          NOT NULL DEFAULT 1      COMMENT '乐观锁 (继承 BaseEntity 约定, 会话结束时回填终态)',

  `create_time`       datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`       datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`         varchar(50)  DEFAULT NULL,
  `update_by`         varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_user_time` (`user_id`, `started_at`),
  KEY `idx_host_time` (`host_id`, `started_at`),
  KEY `idx_running` (`ended_at`),
  KEY `idx_started` (`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='WebShell 终端会话审计';

-- ============== 会话内命令明细 ==============

DROP TABLE IF EXISTS `terminal_session_command`;
CREATE TABLE `terminal_session_command` (
  `id`            varchar(20)  NOT NULL,
  `session_id`    varchar(20)  NOT NULL                COMMENT '逻辑外键 -> terminal_session.id',
  `seq`           int          NOT NULL                COMMENT '会话内第几条命令, 从 1 开始',
  `elapsed_ms`    bigint       NOT NULL                COMMENT '相对会话开始的时间偏移 (毫秒), 用于回放时序',
  `command`       text                                 COMMENT '命令文本 (疑似密码已脱敏为 ******, 超 4KB 截断, Java 端截断预算见 TerminalAuditService.truncate); NULL=空行',
  `redacted`      tinyint(1)   NOT NULL DEFAULT 0      COMMENT '1=该条疑似含密码已脱敏, 0=原文',
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session_seq` (`session_id`, `seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='WebShell 终端会话命令审计';
