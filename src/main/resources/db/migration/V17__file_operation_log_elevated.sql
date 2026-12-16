-- ============================================================
-- StonePlus 文件管理: 审计记录增加 elevated (sudo 高权限) 标记
-- 版本: V17 (V13.5 sudo 高权限通道)
-- 数据库: MySQL 8.0+
--
-- 背景:
--   文件管理 v1 的所有操作都以「SFTP 登录账号」的身份执行, 审计里的 ssh_username
--   就等于真实生效身份, 不需要额外标记。
--   V13.5 增加 sudo 高权限通道后, 同一条 LIST / PREVIEW / EDIT_SAVE 记录可能以
--   **root** 身份发生 (SFTP 无法提权, 高权限操作改走 exec 通道 + sudo)。
--   此时 ssh_username 仍是登录账号名, 单看这一列无法回答
--   「这台机器上的 /etc/ssh/sshd_config 是被谁用 root 身份动过的」——
--   而这恰恰是事后追溯里最关键的一问。
--
-- 为什么单独加列而不是编码进 operation 字符串:
--   operation 的语义是「做了什么」(LIST/PREVIEW/EDIT_SAVE...), elevated 的语义是
--   「以什么身份做的」, 两个维度正交。混在一个字符串里会让既有按 operation 的
--   查询 (idx_operation_time) 全部需要改写成 LIKE, 得不偿失。
--
-- 为什么用 DDL 默认 0 而不是允许 NULL:
--   存量记录 100% 是普通通道产生的, 0 是准确的事实值, 不是"未知"占位 —
--   这与 host_account.password_expire_pending 那种「三态」场景不同 (那里 NULL 有独立语义)。
--   因此新列 NOT NULL DEFAULT 0, 存量行由 ALTER 直接改写为准确值, 无需回填脚本。
--
-- 配套代码:
--   FileAuditService#record 增加 elevated 参数 (由 FileController 的 audited() 传入);
--   FileOperationLog.entity 增加同名字段。
-- ============================================================

SET NAMES utf8mb4;

ALTER TABLE `file_operation_log`
  ADD COLUMN `elevated` tinyint(1) NOT NULL DEFAULT 0
    COMMENT '1=本次操作以 sudo/root 身份执行 (走 exec 提权通道), 0=以登录账号身份执行 (SFTP)'
    AFTER `conflict_count`;

-- 迁移后自检 (期望: 新列为 tinyint(1) NOT NULL DEFAULT 0, 存量行全为 0):
--   SHOW COLUMNS FROM file_operation_log LIKE 'elevated';
--   SELECT elevated, COUNT(*) FROM file_operation_log GROUP BY elevated;
