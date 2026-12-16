-- ============================================================
-- StonePlus 文件管理: 操作审计
-- 版本: V13 (SPEC_FILE_MANAGEMENT §9.2)
-- 数据库: MySQL 8.0+
--
-- 用途:
--   记录每一次远端文件操作: 谁用哪个 SSH 账号在哪台机器上对哪个路径
--   做了什么 (浏览 / 下载 / 上传 / 预览 / 编辑保存 / 建目录 / 改名 / 改权限 / 删除),
--   成败与失败原因.
--
-- 设计取舍 (重要):
--   1. 【insert-only, 复用 terminal_session_command 的范式】
--      继承 CreateOnlyBaseEntity (仅 id + create_time, 无 update 审计列) —
--      审计记录只追加不修改, UPDATE 语义不存在.
--
--   2. 【LIST 也记】
--      文件管理的能力约等于开 shell: root 账号能读 /etc/shadow,
--      NORMAL 账号能读部署目录."谁看过什么"在高敏场景与"谁改了什么"同等重要.
--      LIST 量大 → 审计表膨胀风险由后续按保留期清理兜底 (SPEC §9.3, v2).
--
--   3. 【用户与主机信息做冗余快照】
--      username / ssh_username / host_ip 都是当时值: 用户改名、账号删除后,
--      历史审计记录仍要能还原现场 (与 V12 terminal_session 同一约定).
--
--   4. 【operation 存枚举名字符串】
--      LIST / DOWNLOAD / UPLOAD / PREVIEW / EDIT_SAVE / MKDIR / RENAME /
--      CHMOD / DELETE. PREVIEW 是 SPEC §9.2 表之外的超集 — 预览与下载同为
--      "内容外泄"敏感动作, 不记等于编辑前探测无痕.
--
--   5. 【conflict_count 字段 (SPEC §11.1.1 P0)】
--      同一 host+account+path 在 5 分钟窗口内被 N 次成功 EDIT_SAVE 时,
--      第 N+1 次的 conflict_count = N — 给事后追溯"该文件被多人/多次编辑过,
--      最后保存的是谁"用, 不阻止保存, 仅记录冲突事实.
--      5 分钟内同 host+account+path 命中极罕见, 不加新索引走全表扫.
--
--   6. 【无外键 / 无 DEFAULT (审计字段)】
--      与 V1 起的设计原则一致: 逻辑外键由业务层维护;
--      create_time 无 DEFAULT, 由 Java 端 AuditFillHandler 显式填 UTC.
--
--   7. 【版本号 V13 直用说明】
--      此前一度想用 V13 (V13 描述 = file operation log) + V14 (加 conflict_count)
--      两步拆分, 但 V13 文件此前未 commit, DB 历史里 V13 是 "terminal session
--      command widen" 的陈年记录 (与 file_operation_log 无关, 也无法追溯其原始
--      DDL). dev DB 视为无包袱, 一次 CREATE TABLE 包含全部列, V14 不再使用.
--      后续演进 (加字段 / 加索引) 直接用 V14+ 递增.
--      详见 2026-09-03 review 记录.
-- ============================================================

SET NAMES utf8mb4;

DROP TABLE IF EXISTS `file_operation_log`;
CREATE TABLE `file_operation_log` (
  `id`              varchar(20)  NOT NULL,

  -- ===== 操作者 (快照) =====
  `user_id`         varchar(20)  DEFAULT NULL            COMMENT '逻辑外键 -> user.id; NULL=无登录上下文 (system/测试)',
  `username`        varchar(50)  NOT NULL                COMMENT '冗余登录名快照, 用户改名不影响历史记录',

  -- ===== 目标 (快照) =====
  `host_id`         varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host.id',
  `host_ip`         varchar(50)  NOT NULL                COMMENT '冗余 host.ip 快照',
  `account_id`      varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host_account.id',
  `ssh_username`    varchar(50)  NOT NULL                COMMENT 'SFTP 通道登录的远端账号名快照',

  -- ===== 入口与路径 =====
  `scope`           varchar(20)  NOT NULL                COMMENT '入口类型 (HOST / PROCESS_DEPLOY)',
  `root_path`       varchar(512) NOT NULL                COMMENT '本次入口的根目录 (canonical 后)',
  `path`            varchar(512) NOT NULL                COMMENT '操作路径 (canonical 后, 列表为当前目录)',

  -- ===== 结果 =====
  `operation`       varchar(20)  NOT NULL                COMMENT '操作类型: LIST/DOWNLOAD/UPLOAD/PREVIEW/EDIT_SAVE/MKDIR/RENAME/CHMOD/DELETE',
  `success`         tinyint(1)   NOT NULL                COMMENT '0=失败 1=成功',
  `error_code`      varchar(10)  DEFAULT NULL            COMMENT '失败业务码 (如 30_111), 成功为 NULL',
  `error_message`   varchar(512) DEFAULT NULL            COMMENT '失败原因 (三要素文案), 成功为 NULL',
  `affected_count`  bigint       DEFAULT NULL            COMMENT '影响量: 删除=条目数 / 上传下载=字节数; 其余 NULL',
  `conflict_count`  int          NOT NULL DEFAULT 0     COMMENT '本次保存前 5 分钟窗口内, 同一 host+account+path 成功 EDIT_SAVE 次数 (SPEC §11.1.1 P0 事后追溯锚点, 默认 0 = 无冲突)',

  `create_time`     datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_user_time` (`user_id`, `create_time`),
  KEY `idx_host_time` (`host_id`, `create_time`),
  KEY `idx_operation_time` (`operation`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='远端文件管理操作审计 (insert-only)';
