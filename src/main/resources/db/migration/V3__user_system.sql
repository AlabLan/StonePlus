-- ============================================================
-- StonePlus 用户系统 / RBAC (SPEC v2 §2)
--
-- 三张表:
--   user             用户主表 (含 PENDING_APPROVAL / ACTIVE / LOCKED 状态)
--   user_session     活跃会话 (logout_at IS NULL 表示在线)
--   user_login_log   登录尝试审计 (含失败原因)
--
-- 设计约定 (与 V1/V2 一致):
--   * utf8mb4 / 无 FK / 无软删除
--   * 雪花 ID varchar(20), MyBatis-Plus ASSIGN_ID
--   * DATETIME 无 DB DEFAULT (由 AuditFillHandler / 业务代码填)
--   * 唯一键强校验由 Service 层抛 USER_*_DUPLICATE, DB 唯一键兜底
-- ============================================================

-- ============ 用户主表 ============
CREATE TABLE `user` (
    `id`             varchar(20)  NOT NULL                                COMMENT '雪花 ID, MyBatis-Plus ASSIGN_ID',
    `username`       varchar(50)  NOT NULL                                COMMENT '登录名, 唯一, 大小写敏感',
    `password_hash`  varchar(80)  NOT NULL                                COMMENT 'BCrypt, 60 字符',
    `email`          varchar(100) NOT NULL                                COMMENT '统一 lowercase 存储, 唯一',
    `phone`          varchar(20)  NOT NULL                                COMMENT '1[3-9]开头的11位手机号',
    `role`           varchar(32)  NOT NULL                                COMMENT 'GUEST / USER / POWER_USER / ADMIN',
    `status`         varchar(16)  NOT NULL                                COMMENT 'PENDING_APPROVAL / ACTIVE / LOCKED',
    `last_login_at`  datetime     DEFAULT NULL                            COMMENT '最近一次登录成功时间 (UTC)',
    `last_login_ip`  varchar(64)  DEFAULT NULL                            COMMENT '最近一次登录成功 IP, 审计用',
    `version`        int          NOT NULL DEFAULT 1                      COMMENT '乐观锁',
    `create_time`    datetime     NOT NULL                                COMMENT '创建时间 (UTC), AuditFillHandler 自动填',
    `update_time`    datetime     NOT NULL                                COMMENT '更新时间 (UTC), AuditFillHandler 自动填',
    `create_by`      varchar(50)  DEFAULT NULL                            COMMENT '创建者, AuditFillHandler 自动填',
    `update_by`      varchar(50)  DEFAULT NULL                            COMMENT '更新者, AuditFillHandler 自动填',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    UNIQUE KEY `uk_email` (`email`),
    UNIQUE KEY `uk_phone` (`phone`),
    KEY `idx_role_status` (`role`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统用户';

-- ============ 活跃会话表 ============
-- 仅记成功登录的会话. AuthFilter 用 uk_token O(1) 校验.
CREATE TABLE `user_session` (
    `id`             varchar(20)  NOT NULL                                COMMENT '雪花 ID',
    `user_id`        varchar(20)  NOT NULL                                COMMENT '逻辑外键 -> user.id (无 DB FK)',
    `token`          varchar(64)  NOT NULL                                COMMENT '32 字节随机 hex, 64 字符, 不可猜',
    `ip`             varchar(64)  DEFAULT NULL                            COMMENT 'X-Forwarded-For 优先, 再 RemoteAddr',
    `device`         varchar(100) DEFAULT NULL                            COMMENT 'PC / Mobile / Tablet / Unknown',
    `browser`        varchar(100) DEFAULT NULL                            COMMENT 'Chrome 124 / Safari 17 / ...',
    `os`             varchar(50)  DEFAULT NULL                            COMMENT 'macOS 14 / Windows 11 / ...',
    `login_at`       datetime     NOT NULL                                COMMENT '登录成功时刻 (UTC)',
    `logout_at`      datetime     DEFAULT NULL                            COMMENT '登出时刻 (UTC), NULL=在线',
    `logout_reason`  varchar(32)  DEFAULT NULL                            COMMENT 'USER_LOGOUT / ADMIN_FORCE / PASSWORD_CHANGED / PROFILE_CHANGED / ADMIN_PASSWORD_RESET',
    `create_time`    datetime     NOT NULL                                COMMENT '创建时间 (UTC)',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_token` (`token`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_user_online` (`user_id`, `logout_at`),
    KEY `idx_logout_at` (`logout_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户活跃会话';

-- ============ 登录尝试审计表 ============
-- 记所有登录尝试 (含失败). 失败原因仅 success=0 时填.
CREATE TABLE `user_login_log` (
    `id`             varchar(20)  NOT NULL                                COMMENT '雪花 ID',
    `user_id`        varchar(20)  DEFAULT NULL                            COMMENT '逻辑外键 -> user.id; 用户名不存在时 NULL',
    `username`       varchar(50)  NOT NULL                                COMMENT '尝试登录的用户名 (即使失败也记, 大小写敏感)',
    `success`        tinyint(1)   NOT NULL                                COMMENT '1=成功, 0=失败',
    `failure_reason` varchar(32)  DEFAULT NULL                            COMMENT 'USER_NOT_FOUND / PASSWORD_INCORRECT / USER_LOCKED (仅 success=0 时填)',
    `ip`             varchar(64)  DEFAULT NULL,
    `device`         varchar(100) DEFAULT NULL,
    `browser`        varchar(100) DEFAULT NULL,
    `os`             varchar(50)  DEFAULT NULL,
    `session_id`     varchar(20)  DEFAULT NULL                            COMMENT '成功后回填 user_session.id; 失败=NULL',
    `login_at`       datetime     NOT NULL                                COMMENT '尝试登录时刻 (UTC)',
    `create_time`    datetime     NOT NULL                                COMMENT '创建时间 (UTC)',
    PRIMARY KEY (`id`),
    KEY `idx_user_time` (`user_id`, `login_at` DESC),
    KEY `idx_username_time` (`username`, `login_at` DESC),
    KEY `idx_success_time` (`success`, `login_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录尝试日志 (含失败)';