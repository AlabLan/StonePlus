-- ============================================================
-- StonePlus 企业级权限系统 (SPEC_PERMISSION_SYSTEM §3, Phase 1)
--
-- 三张表:
--   sys_role               角色元数据 (内置 GUEST/USER/POWER_USER/ADMIN 由 Seed 落库)
--   sys_policy             策略行 (p/g 同表, 仅 PUBLISHED 行被 Enforcer 加载)
--   sys_policy_change_log  策略与分配的审计 (CreateOnlyBaseEntity 口径)
--
-- 设计约定 (与 V3 一致):
--   * utf8mb4 / 无 FK / 无软删除 / 无 DROP
--   * 雪花 ID varchar(20), MyBatis-Plus ASSIGN_ID
--   * DATETIME 无 DB DEFAULT (由 AuditFillHandler / 业务代码填)
--   * PUBLISHED 集唯一性 (policy_type, sub_code, obj_code, rule_expr, eft)
--     由 Service 层强校验 (重复拒绝), 不建 DB 部分唯一索引
-- ============================================================

-- ============ 角色元数据 ============
CREATE TABLE `sys_role` (
    `id`          varchar(20)  NOT NULL             COMMENT '雪花 ID, MyBatis-Plus ASSIGN_ID',
    `code`        varchar(64)  NOT NULL             COMMENT '角色码 (r: 前缀之后的部分), 大写/下划线, 如 OPS_READONLY',
    `name`        varchar(64)  NOT NULL             COMMENT '展示名',
    `description` varchar(255) DEFAULT NULL         COMMENT '说明',
    `builtin`     tinyint      NOT NULL DEFAULT 0   COMMENT '1=内置 (GUEST/USER/POWER_USER/ADMIN), 内置不可删/不可改 code',
    `status`      tinyint      NOT NULL DEFAULT 1   COMMENT '0=禁用 (禁用不删 g, 授权判定即失效)',
    `version`     int          NOT NULL DEFAULT 1   COMMENT '乐观锁',
    `create_time` datetime     NOT NULL             COMMENT '创建时间 (UTC), AuditFillHandler 自动填',
    `update_time` datetime     NOT NULL             COMMENT '更新时间 (UTC), AuditFillHandler 自动填',
    `create_by`   varchar(50)  DEFAULT NULL         COMMENT '创建者, AuditFillHandler 自动填',
    `update_by`   varchar(50)  DEFAULT NULL         COMMENT '更新者, AuditFillHandler 自动填',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色元数据';

-- ============ 策略行 (p/g 同表) ============
CREATE TABLE `sys_policy` (
    `id`             varchar(20)   NOT NULL                          COMMENT '雪花 ID, MyBatis-Plus ASSIGN_ID',
    `policy_type`    varchar(1)    NOT NULL                          COMMENT 'p (授权) / g (绑定与继承)',
    `sub_code`       varchar(128)  DEFAULT NULL                      COMMENT 'p: r:{roleCode}; g 行为 NULL',
    `obj_code`       varchar(128)  DEFAULT NULL                      COMMENT 'p: 权限点编码 (可 xxx:* 尾通配); g 行为 NULL',
    `rule_expr`      varchar(2000) NOT NULL DEFAULT 'no_rule'        COMMENT 'ABAC 表达式 (Phase 3 前恒 no_rule)',
    `eft`            varchar(10)   NOT NULL DEFAULT 'allow'          COMMENT 'allow / deny',
    `condition_json` text          DEFAULT NULL                      COMMENT '前端条件语法树 (Phase 3 启用, 预留列)',
    `g_subject`      varchar(128)  DEFAULT NULL                      COMMENT 'g: u:{userId} 或 r:{子角色码}',
    `g_role`         varchar(128)  DEFAULT NULL                      COMMENT 'g: r:{父角色码}',
    `publish_status` varchar(20)   NOT NULL DEFAULT 'PUBLISHED'      COMMENT 'DRAFT / PUBLISHED; g 行恒 PUBLISHED (D10 直改直生效)',
    `remark`         varchar(500)  DEFAULT NULL                      COMMENT '备注',
    `version`        int           NOT NULL DEFAULT 1                COMMENT '乐观锁',
    `create_time`    datetime      NOT NULL                          COMMENT '创建时间 (UTC), AuditFillHandler 自动填',
    `update_time`    datetime      NOT NULL                          COMMENT '更新时间 (UTC), AuditFillHandler 自动填',
    `create_by`      varchar(50)   DEFAULT NULL                      COMMENT '创建者, AuditFillHandler 自动填',
    `update_by`      varchar(50)   DEFAULT NULL                      COMMENT '更新者, AuditFillHandler 自动填',
    PRIMARY KEY (`id`),
    KEY `idx_status_type` (`publish_status`, `policy_type`),
    KEY `idx_obj` (`obj_code`),
    KEY `idx_g_subject` (`g_subject`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限策略行 (p/g 同表)';

-- ============ 策略审计 ============
CREATE TABLE `sys_policy_change_log` (
    `id`          varchar(20)   NOT NULL              COMMENT '雪花 ID, MyBatis-Plus ASSIGN_ID',
    `change_type` varchar(40)   NOT NULL              COMMENT 'GRANT_UPDATE / ROLE_ASSIGN / PUBLISH / SNAPSHOT_RESTORE / ROLE_CREATE / ROLE_DISABLE / ROLE_DELETE',
    `operator`    varchar(50)   NOT NULL              COMMENT '操作人 username (OperatorUtils 取值, 后台线程兜底 system)',
    `detail_json` text          DEFAULT NULL          COMMENT '变更明细 (增/删/改的策略行, 分配前后角色集等)',
    `snapshot_id` varchar(20)   DEFAULT NULL          COMMENT '关联快照 (发布/恢复时), 可空',
    `create_time` datetime      NOT NULL              COMMENT '创建时间 (UTC), AuditFillHandler 自动填',
    PRIMARY KEY (`id`),
    KEY `idx_change_type` (`change_type`),
    KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限策略审计';
