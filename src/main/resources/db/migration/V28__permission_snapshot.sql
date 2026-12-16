-- ============================================================
-- StonePlus 企业级权限系统 Phase 2 (SPEC_PERMISSION_SYSTEM §3 D9)
--
-- 一张表:
--   sys_policy_snapshot  策略快照 (发布前自动快照 + 发布新快照 is_head 指针,
--                        checksum 去重, 恢复快照=恢复到草稿区, 须人工再发布)
--
-- 设计约定 (与 V3/V27 一致):
--   * utf8mb4 / 无 FK / 无软删除 / 无 DROP
--   * 雪花 ID varchar(20), MyBatis-Plus ASSIGN_ID
--   * CreateOnly (无 version/update 列), create_time 由 AuditFillHandler 填
-- ============================================================

CREATE TABLE `sys_policy_snapshot` (
    `id`            varchar(20)   NOT NULL              COMMENT '雪花 ID, MyBatis-Plus ASSIGN_ID',
    `name`          varchar(128)  NOT NULL              COMMENT '快照名 (自动快照带时间戳)',
    `description`   varchar(255)  DEFAULT NULL          COMMENT '说明',
    `policy_count`  int           NOT NULL              COMMENT '快照包含的 p 策略行数',
    `snapshot_data` longtext      NOT NULL              COMMENT '整集 PUBLISHED p 的 JSON 数组 (DTO 化剔除审计字段)',
    `checksum`      varchar(64)   NOT NULL              COMMENT 'SHA256 (snapshot_data 规整文本), 去重用',
    `is_head`       tinyint       NOT NULL DEFAULT 0    COMMENT '1=当前生效集快照指针 (全表至多一行)',
    `create_time`   datetime      NOT NULL              COMMENT '创建时间 (UTC), AuditFillHandler 自动填',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_checksum` (`checksum`),
    KEY `idx_is_head` (`is_head`),
    KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限策略快照';
