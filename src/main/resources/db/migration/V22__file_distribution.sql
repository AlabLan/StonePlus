-- =====================================================================
-- V22: 文件分发 (File Distribution, SPEC_FILE_DISTRIBUTION)
--
-- 两张自见表, 与通用 task 系统完全解耦 (SPEC §0.10 四个不碰):
--   * file_dist_task: 主表 = 草稿即记录, 状态机
--     DRAFT → PENDING → RUNNING → (SUCCESS|PARTIAL|FAILED|CANCELLED);
--   * file_dist_item: 行记录表, 导入时 INSERT, 执行中由行 runner 单线程
--     逐行 UPDATE (状态机推进 + 进度回写), 行终态一次性写 command_log.
--
-- 实体形态对齐 task 系统 (Task / CreateOnlyBaseEntity 先例):
--   * 无 version 列 — 行 runner 是单写者, 任务级 CAS claim 走自定义 SQL,
--     不依赖 MyBatis-Plus 乐观锁 (Task.java 类注释同一结论);
--   * create_time NOT NULL 无默认, 由 AuditFillHandler 显式填 UTC;
--   * 时间列严禁 NOW(), 应用层 UtcInstantTypeHandler / Instant 参数写入;
--   * 主机/账号 id 用逻辑外键 (varchar(20)), IP/用户名快照列冗余存储 —
--     行详情/预检标注免联表, 且主机删除后结果仍可读.
-- =====================================================================

DROP TABLE IF EXISTS `file_dist_task`;
CREATE TABLE `file_dist_task` (
  `id`               varchar(20)   NOT NULL,
  `status`           varchar(16)   NOT NULL DEFAULT 'DRAFT'
                     COMMENT 'DRAFT/PENDING/RUNNING/SUCCESS/PARTIAL/FAILED/CANCELLED',
  `upload_file_name` varchar(255)  DEFAULT NULL COMMENT '原始 Excel 文件名 (审计线索)',
  `operator`         varchar(50)   DEFAULT NULL COMMENT '提交人',
  `row_count`        int           NOT NULL DEFAULT 0  COMMENT '解析总行数',
  `valid_count`      int           NOT NULL DEFAULT 0  COMMENT '可执行行数 (PENDING)',
  `invalid_count`    int           NOT NULL DEFAULT 0  COMMENT '无效行数 (INVALID)',
  `preflight_status` varchar(16)   NOT NULL DEFAULT 'NONE' COMMENT 'NONE/PASSED/FAILED',
  `preflight_at`     datetime      DEFAULT NULL COMMENT '最近一次预检时刻, UTC (NULL=从未预检)',
  `success_count`    int           NOT NULL DEFAULT 0,
  `failed_count`     int           NOT NULL DEFAULT 0,
  `skipped_count`    int           NOT NULL DEFAULT 0,
  `cancelled_count`  int           NOT NULL DEFAULT 0,
  `error_message`    varchar(1024) DEFAULT NULL COMMENT '任务级错误 (如服务重启中断)',
  `started_at`       datetime      DEFAULT NULL COMMENT '开始执行时刻, UTC',
  `finished_at`      datetime      DEFAULT NULL COMMENT '终态时刻, UTC',
  `duration_ms`      bigint        DEFAULT NULL COMMENT '执行耗时 (毫秒)',
  `create_time`      datetime      NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_status` (`status`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件分发任务主表 (草稿即记录)';

DROP TABLE IF EXISTS `file_dist_item`;
CREATE TABLE `file_dist_item` (
  `id`                varchar(20)   NOT NULL,
  `task_id`           varchar(20)   NOT NULL COMMENT '逻辑外键 -> file_dist_task.id',
  `row_num`           int           NOT NULL COMMENT 'Excel 行号',
  -- ---- 源侧 (LOCAL 时 host/account 为空) ----
  `src_location`      varchar(16)   NOT NULL COMMENT 'REMOTE/LOCAL (源位置)',
  `src_type`          varchar(16)   NOT NULL COMMENT 'FILE/DIR (源类型)',
  `src_host_id`       varchar(20)   DEFAULT NULL,
  `src_account_id`    varchar(20)   DEFAULT NULL,
  `src_ip`            varchar(50)   DEFAULT NULL COMMENT '源主机 IP 快照 (展示 + 预检标注)',
  `src_username`      varchar(50)   DEFAULT NULL COMMENT '源账号快照',
  `src_path`          varchar(1024) NOT NULL COMMENT '文件=文件路径; 目录=目录路径',
  -- ---- 目标侧 ----
  `dst_host_id`       varchar(20)   NOT NULL,
  `dst_account_id`    varchar(20)   NOT NULL,
  `dst_ip`            varchar(50)   NOT NULL COMMENT '目标主机 IP 快照',
  `dst_username`      varchar(50)   NOT NULL COMMENT '目标账号快照',
  `dst_path`          varchar(1024) NOT NULL COMMENT '文件=完整路径含文件名; 目录=目标父目录',
  `dst_name`          varchar(255)  DEFAULT NULL COMMENT '目录解包后的名称 (NULL=源目录同名); 文件模式恒 NULL',
  `mkdir_flag`        tinyint(1)    NOT NULL DEFAULT 0 COMMENT '目标父目录不存在时是否 mkdir -p',
  `exist_policy`      varchar(24)   NOT NULL COMMENT 'SKIP/OVERWRITE/BACKUP_OVERWRITE (DIR 行禁止 OVERWRITE)',
  `pre_command`       text          NULL COMMENT '目标侧传输前命令 (可空)',
  `post_command`      text          NULL COMMENT '目标侧传输后命令 (可空)',
  -- ---- 状态机 ----
  `status`            varchar(16)   NOT NULL COMMENT 'INVALID/PENDING/RUNNING/SUCCESS/SKIPPED/FAILED/CANCELLED',
  `stage`             varchar(24)   DEFAULT NULL COMMENT '当前阶段 (RUNNING 时展示用)',
  `fail_stage`        varchar(24)   DEFAULT NULL COMMENT '失败阶段 (PARSE/PRECHECK/各执行阶段)',
  `error_category`    varchar(32)   DEFAULT NULL COMMENT '错误分类 (FileDistErrorCategory)',
  `error_message`     varchar(1024) DEFAULT NULL COMMENT '用户可读文案 (账号/路径/远端原因三要素)',
  -- ---- 校验与进度 ----
  `src_md5`           varchar(64)   DEFAULT NULL COMMENT '源侧 md5 (目录模式=打包产物 md5)',
  `dst_md5`           varchar(64)   DEFAULT NULL COMMENT '目标侧 md5 (post 失败时证明文件已落位)',
  `src_file_size`     bigint        DEFAULT NULL COMMENT '源侧大小 (目录=打包产物大小, 预检期为 du 估算)',
  `bytes_transferred` bigint        NOT NULL DEFAULT 0 COMMENT 'TRANSFER 阶段节流回写, 进度分子',
  `dst_exists`        tinyint(1)    DEFAULT NULL COMMENT '预检发现目标同名文件/目录已存在 (展示用)',
  `backup_path`       varchar(1120) DEFAULT NULL COMMENT '实际备份路径 (BACKUP 阶段写入, 恢复线索)',
  `command_log`       mediumtext    NULL COMMENT '命令日志 JSON (行终态一次性写入, SPEC §4.1)',
  `duration_ms`       bigint        DEFAULT NULL COMMENT '行耗时 (毫秒)',
  `create_time`       datetime      NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_task_id` (`task_id`),
  KEY `idx_task_status` (`task_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件分发行记录表 (一行 = 一个源到目标的分发)';
