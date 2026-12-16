-- V34: task.config_json TEXT(64KB) → MEDIUMTEXT(16MB)
-- 事故 (2026-11-12 定案): 生产 checkSsh(06:17) + getExpireTime(07:11) 两个 ALL 模式
-- 每日调度自 11-11 起静默死亡 — 全量账号涨到 992+ 时, config_json 序列化体
-- (accountIds 数组 + accountIdByIdentityKey id→id 自映射, 每账号 ≈66 字节)
-- 超过 TEXT 65,535 字节上限, INSERT 报 Data too long, 触发全程无 task 记录.
-- 阈值精算: 990 账号 = 65,409 B 侥幸过关, 992 = 65,541 B 溢出; 事故时 1003 = 66,267 B.
-- MEDIUMTEXT 上限 16MB, 按 66B/账号可容 ~24 万账号; 仓库既有惯例同为 mediumtext/longtext
-- (V22 command_log / V28 snapshot_data), V2 的 text 是漏网之鱼.
ALTER TABLE `task` MODIFY COLUMN `config_json` mediumtext NOT NULL
  COMMENT '注入 @type 字段的 config JSON, 复用 SshOperationConfig 多态反序列化 (MEDIUMTEXT: TEXT 64KB 曾被全量账号 config 溢出, 见 2026-11-12 事故)';
