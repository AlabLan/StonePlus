-- ============================================================
-- StonePlus SSH 账号密码变更日志 (change_password_log)
-- 版本: V18
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4
--
-- 用途 (SPEC_CHANGE_PASSWORD §2.3, D3 + D18 单表多源):
--   一张表覆盖两个来源的密码变更事实:
--     - HOST_SSH         主机侧 SSH 改密 (changePassword op, SSH 上去跑 chpasswd)
--     - PLATFORM_STORED  库内存储密码编辑 (账号编辑表单 / 重置密码, 只改平台密文不动远端)
--   前者 task_id 非空, 后者 task_id 恒 NULL (不经任务系统).
--
-- 为什么合并成一张表 (而非像 resetexpiry 那样 item 表 + 日志表双写):
--   1. 库内存储密码编辑此前【零审计记录】—— 是平台唯一的密码变更黑洞; 单表多源
--      让它与主机侧改密共享同一份查询与追溯能力, 而不是各写一套.
--   2. TaskItemWriter 是 op 自定义 SPI (Pipeline 完全不读 item 表), 表结构有自由
--      把 task 维度做成可空. 三个读方 (任务详情 / 账号历史 / 未来日志查询页)
--      查同一张表, "剔除 task 字段"由查询投影解决, 不需要分表.
--   3. 避免 resetexpiry 的 account_check_item + reset_expiry_log 双写冗余.
--
-- 设计取舍 (重要):
--   1. 【明文永不落表】
--      old_password_cipher / new_password_cipher 两列都是 CryptoUtils AES 密文
--      (与 host_account.password 同 key), 且【所有 API 一律 select 排除】——
--      与 command_log 的排除方式一致. ResultHandler 路径不接触明文:
--      新密文直接取 config 里的那份 (提交侧已加密), 老密文在 resolve 阶段快照.
--
--   2. 【new_password_cipher 所有行都写, 含失败/STATE_UNKNOWN】
--      防"假失败丢密码": 当 chpasswd 自称成功但 shadow 指纹未变化 (STATE_UNKNOWN) 时,
--      平台认为没改成, 而主机上可能已经改了 —— 此时本列是【唯一能找回新密码的地方】.
--
--   3. 【verified / ciphertext_synced 与 result 正交】
--      result 只说"这次改密动作的判定", verified 说"有没有 shadow 级证据",
--      ciphertext_synced 说"平台侧密文有没有跟上". 三者分开才能回答
--      "远端改了但平台没改" 这类漂移问题.
--
--   4. 【operator 是业务列而非审计列】
--      实体继承 CreateOnlyBaseEntity (基类无 create_by), operator 由写入方显式 set:
--      HOST_SSH 行 = task.operator (发起人), PLATFORM_STORED 行 = SecurityContext 当前人.
--
--   5. 【无外键 / NOT NULL datetime 无 DEFAULT】
--      与 V1 起的设计原则一致: 逻辑外键由业务层维护; create_time 无 DEFAULT,
--      必须由 Java 端 AuditFillHandler 显式填 UTC (杜绝 MySQL 服务端 CURRENT_TIMESTAMP
--      用 session 时区字面量污染 UTC 列).
--
-- 索引:
--   idx_task         任务详情的"按 taskId 分页" (HOST_SSH 行唯一入口)
--   idx_account_time 账号详情的"改密历史"倒序翻页 (对齐 V4 reset_expiry_log 的 idx_account_time)
--   未来日志查询页 (按时间/来源/操作人过滤) 落地时按实际过滤组合再补索引, 不预建.
-- ============================================================

SET NAMES utf8mb4;

DROP TABLE IF EXISTS `change_password_log`;
CREATE TABLE `change_password_log` (
  `id`                  varchar(20)  NOT NULL                COMMENT '主键',
  `source`              varchar(32)  NOT NULL                COMMENT '来源: HOST_SSH=主机侧SSH改密 / PLATFORM_STORED=库内存储密码编辑',
  `task_id`             varchar(20)  DEFAULT NULL            COMMENT '所属任务 → task.id (仅 HOST_SSH 行; PLATFORM_STORED 行 NULL)',
  `account_id`          varchar(20)  NOT NULL                COMMENT '目标账号 ID → host_account.id (HOST_SSH 行取 outcome.targetId())',
  `ip`                  varchar(64)  NOT NULL                COMMENT '目标主机 IP',
  `port`                int          NOT NULL                COMMENT 'SSH 端口',
  `username`            varchar(64)  NOT NULL                COMMENT '目标账号用户名',
  `operator`            varchar(64)  DEFAULT NULL            COMMENT '发起人 (HOST_SSH=task.operator; PLATFORM_STORED=编辑人)',
  `executor_account_id` varchar(20)  DEFAULT NULL            COMMENT '实际执行账号 (凭据降级后; 仅 HOST_SSH) → host_account.id',
  `executor_type`       varchar(32)  DEFAULT NULL            COMMENT '实际执行账号类型 (仅 HOST_SSH)',
  `strategy`            varchar(16)  DEFAULT NULL            COMMENT 'CHPASSWD / MANUAL_EDIT',
  `result`              varchar(32)  NOT NULL                COMMENT 'SUCCESS / FAILED (见 CheckResult)',
  `category`            varchar(32)  DEFAULT NULL            COMMENT 'FailureCategory.name(); 成功=NULL',
  `verified`            tinyint(1)   NOT NULL DEFAULT 0      COMMENT 'HOST_SSH: shadow 指纹确认变更=1 / 指纹不可得=0; PLATFORM_STORED 恒 0 (不适用)',
  `ciphertext_synced`   tinyint(1)   NOT NULL DEFAULT 0      COMMENT '平台存储密码是否已同步为 new_password_cipher (PLATFORM_STORED 恒 1)',
  `message`             varchar(500) DEFAULT NULL            COMMENT '失败信息 (已脱敏; 对齐 Pipeline 480 截断)',
  `before_expire_time`  datetime     DEFAULT NULL            COMMENT '改密前过期时间, UTC 时刻 (PLATFORM_STORED 行 NULL)',
  `before_never_expire` tinyint(1)   NOT NULL DEFAULT 0      COMMENT '改密前是否永不过期 (true 时 before_expire_time 必须为 NULL)',
  `after_expire_time`   datetime     DEFAULT NULL            COMMENT '改密后过期时间, UTC 时刻 (同连接 chage -l 回查值; 回查失败=NULL)',
  `after_never_expire`  tinyint(1)   NOT NULL DEFAULT 0      COMMENT '改密后是否永不过期 (true 时 after_expire_time 必须为 NULL)',
  `old_password_cipher` varchar(512) DEFAULT NULL            COMMENT '被覆盖前平台持有的密码 AES 密文快照 (所有 API 永不返回)',
  `new_password_cipher` varchar(512) DEFAULT NULL            COMMENT '本次设置的新密码 AES 密文 (所有行都写, 含失败/STATE_UNKNOWN — 防假失败丢密码; 所有 API 永不返回)',
  `command_log`         json         DEFAULT NULL            COMMENT '命令记录 JSON (仅 HOST_SSH; 命令串固定无密码, 指纹已脱敏)',
  `create_time`         datetime     NOT NULL                COMMENT '创建时刻 = 改密执行时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_account_time` (`account_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SSH 账号密码变更日志 (主机侧 SSH 改密 + 库内存储密码编辑, 单表多源)';
