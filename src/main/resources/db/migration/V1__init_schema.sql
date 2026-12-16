-- ============================================================
-- StonePlus DEMO 初始数据库 Schema
-- 版本: V1
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
-- 设计原则:
--   1. 无软删除 (deleted 字段): 禁用走 status, 删除走真删
--   2. 无外键约束: 跨数据库兼容, 级联删除由业务层控制
--   3. host_account.ip 冗余 host.ip: SSH 框架按 (ip, username) 直查, 免 JOIN
--   4. 唯一键不含 deleted: 真删后立即可复用
--   5. 所有 datetime 列按 UTC 时刻存储 (不带时区字面量).
--      - 业务写入: 走 UtcInstantTypeHandler, Java 端显式按 UTC 字符串字面量 setString 写入, 100% 与 DB 时区解耦
--      - 所有 NOT NULL datetime 列不设 DEFAULT: 必须由 Java 端显式填值 (BaseEntity + AuditFillHandler 保证).
--        任何绕过 Java 路径的写入 (DBA / 第三方工具 / 漏配审计的实体) 会立即在 SQL 层报错,
--        杜绝 MySQL 服务端 CURRENT_TIMESTAMP 用 session 时区字面量污染 UTC 列.
--   6. host 表的业务字段 (ssh_port / os_type / status / created_source) 不设 DB DEFAULT:
--      必须由 Java 端 io.github.alablan.stoneplus.host.service.HostDefaults 显式设置.
--      DB 不兜底, 任何漏配会在 SQL 层暴露, 避免 Service 层和 DB 默认值两套语义分裂.
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 主机 (机器身份, 1 台 = 1 行) ==============

DROP TABLE IF EXISTS `host`;
CREATE TABLE `host` (
  `id`                  varchar(20)   NOT NULL,
  `ip`                  varchar(50)   NOT NULL                COMMENT '主 IP, 自然键',
  `second_ip`           varchar(50)   DEFAULT NULL            COMMENT '备用 IP',
  `ssh_port`            int           NOT NULL                COMMENT 'SSH 端口, 该机器所有账号共用, 默认 22 由 HostDefaults 兜底',
  `hostname`            varchar(100)  DEFAULT NULL,
  `os_type`             varchar(20)   DEFAULT NULL            COMMENT '操作系统大类: Linux/Windows/Aix, 默认 Linux 由 HostDefaults 兜底; SSH 采集到真实值后覆盖',

  -- ===== 资产信息: 基础 10 项 (无 sudo 可采, VERIFIED 判定依赖这组) =====
  `os_distribution`     varchar(32)   DEFAULT NULL            COMMENT '发行版, 如 centos/ubuntu/windows',
  `os_version`          varchar(32)   DEFAULT NULL            COMMENT '发行版版本, 如 7.9/22.04/2019',
  `kernel_version`      varchar(64)   DEFAULT NULL            COMMENT '内核版本, uname -r',
  `arch`                varchar(16)   DEFAULT NULL            COMMENT 'CPU 架构, uname -m',
  `cpu_model`           varchar(128)  DEFAULT NULL            COMMENT 'CPU 型号, /proc/cpuinfo',
  `cpu_physical_cores`  int           DEFAULT NULL            COMMENT 'CPU 物理核数',
  `cpu_logical_cores`   int           DEFAULT NULL            COMMENT 'CPU 逻辑核数',
  `memory_total_mb`     bigint        DEFAULT NULL            COMMENT '物理内存总量, MB',
  `disk_total_gb`       bigint        DEFAULT NULL            COMMENT '磁盘总容量, GB',
  `hypervisor_type`     varchar(16)   DEFAULT NULL            COMMENT '虚拟化类型, bare/kvm/vmware/docker',

  -- ===== 资产信息: 身份识别 3 项 (需 sudo, 允许为 null) =====
  `manufacturer`        varchar(64)   DEFAULT NULL            COMMENT '厂商, dmidecode -s system-manufacturer',
  `product_name`        varchar(64)   DEFAULT NULL            COMMENT '机型, dmidecode -s system-product-name',
  `serial_number`       varchar(64)   DEFAULT NULL            COMMENT '出厂序列号, dmidecode -s system-serial-number',

  `description`         varchar(500)  DEFAULT NULL,
  `status`              varchar(32)   NOT NULL                COMMENT '生命周期: UNVERIFIED/VERIFIED/DISABLED/FAILED (见 HostStatus), 默认 UNVERIFIED 由 HostDefaults 兜底',
  `created_source`      varchar(16)   DEFAULT NULL            COMMENT '来源: IMPORT/MANUAL/DISCOVERY (见 CreatedSource), 创建时一次性写入, 默认 MANUAL 由 HostDefaults 兜底',
  `last_collected_at`             datetime      DEFAULT NULL            COMMENT '最近一次采集资产信息的时间 (UTC 时刻)',
  `last_collected_by_account_id`  varchar(20)   DEFAULT NULL            COMMENT '逻辑外键 -> host_account.id, 采集所用的账号',
  `last_collect_error`           varchar(512)  DEFAULT NULL            COMMENT '最近一次采集失败的错误信息, 成功时为 NULL',
  `version`             int           NOT NULL DEFAULT 1      COMMENT '乐观锁',
  `create_time`         datetime      NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`         datetime      NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`           varchar(50)   DEFAULT NULL,
  `update_by`           varchar(50)   DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ip` (`ip`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='纳管主机';

-- ============== 主机账号 (1 台机器可多个账号) ==============

DROP TABLE IF EXISTS `host_account`;
CREATE TABLE `host_account` (
  `id`                       varchar(20)  NOT NULL,
  `host_id`                  varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host.id, 由业务层维护一致性',
  `ip`                       varchar(50)  NOT NULL                COMMENT '冗余 host.ip, SSH 框架按 (ip, username) 直查',
  `username`                 varchar(50)  NOT NULL,
  `password`                 varchar(500) DEFAULT NULL            COMMENT 'AES-128-CBC 加密',
  `account_type`             varchar(16)  NOT NULL                COMMENT 'ROOT / SUDO_NOPASS / SUDO_PASS / NORMAL',
  `password_expire_time`     datetime     DEFAULT NULL            COMMENT '已确认的密码过期时间; NULL+pending=0 表示永不过期 (UTC 时刻)',
  `password_expire_pending`  tinyint(1)   NOT NULL DEFAULT 0      COMMENT '1=待异步查询真实过期时间, 0=已确认',
  `last_check_time`          datetime     DEFAULT NULL            COMMENT 'checkSsh 验证该账号的时间 (UTC 时刻)',
  `last_check_result`        varchar(32)  DEFAULT NULL            COMMENT 'SUCCESS/FAILED (见 CheckResult), NULL=未做过 checkSsh',
  `last_check_category`      varchar(32)  DEFAULT NULL            COMMENT '最后一次失败的分类 (见 FailureCategory); NULL=未做过 OR 上次成功',
  `version`                  int          NOT NULL DEFAULT 1      COMMENT '乐观锁',
  `create_time`              datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`              datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`                varchar(50)  DEFAULT NULL,
  `update_by`                varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ip_user` (`ip`, `username`),
  KEY `idx_host_id` (`host_id`),
  KEY `idx_host_type` (`host_id`, `account_type`),
  KEY `idx_pending` (`password_expire_pending`),
  KEY `idx_last_check_category` (`last_check_category`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主机账号 (1 台机器 N 个账号)';

-- ============== 标签 ==============

DROP TABLE IF EXISTS `host_label`;
CREATE TABLE `host_label` (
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主机标签';

-- ============== 主机-标签关联 ==============

DROP TABLE IF EXISTS `host_label_relation`;
CREATE TABLE `host_label_relation` (
  `id`            varchar(20)  NOT NULL,
  `host_id`       varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host.id',
  `label_id`      varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host_label.id',
  `create_time`   datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_host_id` (`host_id`),
  KEY `idx_label_id` (`label_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主机-标签关联';

-- ============== 账号检查/查询历史 (统一表) ==============

DROP TABLE IF EXISTS `host_account_check_log`;
CREATE TABLE `host_account_check_log` (
  `id`           varchar(20)  NOT NULL,
  `account_id`   varchar(20)  NOT NULL                COMMENT '逻辑外键 -> host_account.id',
  `check_type`   varchar(16)  NOT NULL                COMMENT 'LOGIN_CHECK / EXPIRE_QUERY / PASSWORD_RESET',
  `check_time`   datetime     NOT NULL                                       COMMENT '校验执行时刻, UTC 时间字面量 (由 Java 端 UtcInstantTypeHandler 写入)',
  `result`       varchar(32)  NOT NULL                COMMENT 'SUCCESS/FAILED (见 CheckResult)',
  `category`     varchar(32)  DEFAULT NULL            COMMENT '结果分类 (FailureCategory); 成功=NULL',
  `password`     varchar(255) DEFAULT NULL            COMMENT '检测时使用的密码 (AES-128-CBC 加密, 与 host_account.password 同 key/同算法). 审计用, 与 log 同保留期 (P2.5 90 天 cron).',
  `message`      varchar(500) DEFAULT NULL            COMMENT '错误信息或附加说明',
  `expire_time`  datetime     DEFAULT NULL            COMMENT '仅 EXPIRE_QUERY: 真实查询到的过期时间 (UTC 时刻)',
  `create_time`  datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_account_type_time` (`account_id`, `check_type`, `check_time` DESC),
  KEY `idx_log_category_time` (`category`, `check_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号检查/查询历史 (统一)';

-- ============== 账号批量导入任务 ==============

DROP TABLE IF EXISTS `account_import_task`;
CREATE TABLE `account_import_task` (
  `id`                varchar(20)  NOT NULL,
  `status`            varchar(16)  NOT NULL DEFAULT 'PENDING'  COMMENT 'PENDING/PROCESSING/SUCCESS/FAILED/PARTIAL',
  `total_rows`        int          NOT NULL,
  `success_count`     int          NOT NULL DEFAULT 0          COMMENT 'INSERT 成功的行',
  `overwrite_count`   int          NOT NULL DEFAULT 0          COMMENT '覆盖更新的行',
  `fail_count`        int          NOT NULL DEFAULT 0          COMMENT '失败行',
  `expire_pending`    int          NOT NULL DEFAULT 0          COMMENT '需要异步查 expire_time 的账号数',
  `expire_synced`     int          NOT NULL DEFAULT 0          COMMENT '已同步 expire_time 的账号数',
  `expire_status`     varchar(16)  NOT NULL DEFAULT 'WAITING'  COMMENT 'WAITING/RUNNING/DONE/PARTIAL',
  `file_name`         varchar(255) DEFAULT NULL,
  `operator`          varchar(50)  DEFAULT NULL,
  `create_time`       datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `finished_at`       datetime     DEFAULT NULL                                COMMENT '任务完成时刻, UTC 时间字面量 (NULL=未完成, 由 Java 端 UtcInstantTypeHandler 写入)',
  PRIMARY KEY (`id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号批量导入任务';

-- ============== 导入任务每行结果 ==============

DROP TABLE IF EXISTS `account_import_row`;
CREATE TABLE `account_import_row` (
  `id`             varchar(20)  NOT NULL,
  `task_id`        varchar(20)  NOT NULL                  COMMENT '逻辑外键 -> account_import_task.id',
  `row_num`        int          NOT NULL,
  `ip`             varchar(50)  DEFAULT NULL,
  `username`       varchar(50)  DEFAULT NULL,
  `account_type`   varchar(16)  DEFAULT NULL,
  `overwrite`      tinyint(1)   NOT NULL DEFAULT 0,
  `status`         varchar(16)  NOT NULL                  COMMENT 'SUCCESS / OVERWRITTEN / SKIPPED / FAILED',
  `error_message`  varchar(500) DEFAULT NULL,
  `host_created`   tinyint(1)   NOT NULL DEFAULT 0        COMMENT '1=本次导入自动创建了 host',
  `account_id`     varchar(20)  DEFAULT NULL              COMMENT '成功后回填 host_account.id',
  `create_time`    datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_task_id` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='导入任务每行结果';

SET FOREIGN_KEY_CHECKS = 1;