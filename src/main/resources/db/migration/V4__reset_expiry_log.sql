-- ============================================================
-- StonePlus 账号密码延期历史表 (reset_expiry_log)
-- 版本: V4
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途:
--   resetExpiry Operation 的独立历史表. 记录每次延期的:
--     - target (被延期账号) / executor (SSH 执行账号) 二元身份
--     - before / after 过期时间对比 + never 标记 (区分"已确认永不过期"与"未知/失败")
--     - 成功/失败结果 + 失败分类 + 使用的策略 (CHAGE_D / CHPASSWD)
--
-- 设计原则 (与 V1/V2/V3 一致):
--   1. 无外键约束: 跨数据库兼容, 级联删除由业务层控制
--   2. 无软删除 (deleted 字段): 历史表只插不改, 不需要软删除
--   3. NOT NULL datetime 列无 DB DEFAULT: 必须由 Java 端 AuditFillHandler 显式填值
--      杜绝 MySQL 服务端 CURRENT_TIMESTAMP 用 session 时区字面量污染 UTC 列
--   4. 业务时间字段 (before_expire_time / after_expire_time) 配合 never_expire 布尔标记
--      区分"已确认永不过期"与"未知/未查询"两种 NULL 语义
--
-- 与 host_account_check_log 的分工:
--   - host_account_check_log: checkSsh / getExpireTime 通用查询的历史
--   - reset_expiry_log:      resetExpiry 专属历史, 含 before/after 对比 + never 标记
--     (不放回 check_log 因为 check_log 表名偏 check 语义, 且无法直观对比 before/after)
-- ============================================================

DROP TABLE IF EXISTS `reset_expiry_log`;
CREATE TABLE `reset_expiry_log` (
  `id`                  varchar(20)  NOT NULL                COMMENT '主键',
  `account_id`          varchar(20)  NOT NULL                COMMENT '目标账号 ID (被延期那个) → host_account.id (逻辑外键)',
  `executor_account_id` varchar(20)  DEFAULT NULL            COMMENT '执行账号 ID (SSH 上去干活的; NULL=快速失败未执行) → host_account.id (逻辑外键)',
  `result`              varchar(32)  NOT NULL                COMMENT 'SUCCESS / FAILED (见 CheckResult)',
  `category`            varchar(32)  DEFAULT NULL            COMMENT '结果分类 (FailureCategory.name()); 成功=NULL',
  `strategy`            varchar(16)  DEFAULT NULL            COMMENT 'CHAGE_D / CHPASSWD (仅成功路径)',
  `message`             varchar(500) DEFAULT NULL            COMMENT '错误信息或策略链失败汇总',
  `before_expire_time`  datetime     DEFAULT NULL            COMMENT '延期前的密码过期时间, UTC 时刻',
  `before_never_expire` tinyint(1)   NOT NULL DEFAULT 0       COMMENT '延期前账号是否永不过期 (true 时 before_expire_time 必须为 NULL)',
  `after_expire_time`   datetime     DEFAULT NULL            COMMENT '延期后的密码过期时间, UTC 时刻 (NULL=延期失败或 fan-out 未完成)',
  `after_never_expire`  tinyint(1)   NOT NULL DEFAULT 0       COMMENT '延期后账号是否永不过期 (true 时 after_expire_time 必须为 NULL)',
  `create_time`         datetime     NOT NULL                COMMENT '创建时刻 = 延期执行时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_account_time` (`account_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号密码延期历史 (target/executor 二元记录 + before/after 对比 + never 标记)';