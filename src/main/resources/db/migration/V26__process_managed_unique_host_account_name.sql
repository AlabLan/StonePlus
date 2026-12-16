-- =====================================================================
-- V26: process_managed 唯一键放宽 — 同主机下唯一 → 同主机同 SSH 账号下唯一
--
-- 动机: 一台机器上不同用户在不同目录运行同名实例是合理的
--   (如 root 与 appuser 各跑一套 app), 旧唯一键 uk_host_name(host_id, name)
--   把它们当成重复, 导入/手工创建第二条一律被拒。
-- 新唯一键 uk_host_account_name(host_id, account_id, name):
--   account_id 经 host_account 的 uk_ip_user 唯一且强绑定 host,
--   即以 (IP, 用户名) 区分 — 服务名的唯一域从"主机"收窄到"主机+SSH 账号"。
-- 存量数据无需清洗: 新键严格弱于旧键, 旧数据必然满足。
-- 同步代码: ProcessManagedMapper.selectByHostIdAccountIdAndName /
--   ProcessManagedServiceImpl create/update 校验 / 服务导入表内去重 key。
-- =====================================================================

ALTER TABLE `process_managed`
  DROP KEY `uk_host_name`,
  ADD UNIQUE KEY `uk_host_account_name` (`host_id`, `account_id`, `name`)
  COMMENT '同主机同 SSH 账号下纳管服务名唯一, 防用户重复建同名纳管';
