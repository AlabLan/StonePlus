-- =====================================================================
-- V23: file_dist_item 业务列放宽为可空 (V22 约束缺陷修复)
--
-- 根因: 解析失败的行 (主机不存在 / 账号缺失 / 禁用 / 必填缺失 / 下拉值非法)
-- 以 INVALID 状态落库, 其业务列 (host/account 解析产物、IP 快照、路径、
-- 下拉枚举) 合法地为 NULL — V22 却把其中一批定义成 NOT NULL, 导致
-- "填了平台不存在的目标主机" 的 Excel 上传即 500
-- (Field 'dst_host_id' doesn't have a default value).
--
-- 语义: file_dist_item 中只有"结构性"列 (id / task_id / row_num / status /
-- create_time / bytes_transferred) 保持 NOT NULL; 业务列一律可空,
-- 由应用层校验链保证可执行行的完整性 (静态校验 → 预检 → 执行期复核).
-- =====================================================================

ALTER TABLE `file_dist_item`
  MODIFY COLUMN `src_location`   varchar(16)   DEFAULT NULL COMMENT 'REMOTE/LOCAL (源位置; INVALID 行可能为空)',
  MODIFY COLUMN `src_type`       varchar(16)   DEFAULT NULL COMMENT 'FILE/DIR (源类型; INVALID 行可能为空)',
  MODIFY COLUMN `src_path`       varchar(1024) DEFAULT NULL COMMENT '文件=文件路径; 目录=目录路径 (必填缺失的 INVALID 行为空)',
  MODIFY COLUMN `dst_host_id`    varchar(20)   DEFAULT NULL COMMENT '逻辑外键 -> host.id (解析失败的 INVALID 行为空)',
  MODIFY COLUMN `dst_account_id` varchar(20)   DEFAULT NULL COMMENT '逻辑外键 -> host_account.id (解析失败的 INVALID 行为空)',
  MODIFY COLUMN `dst_ip`         varchar(50)   DEFAULT NULL COMMENT '目标主机 IP 快照 (必填缺失的 INVALID 行为空)',
  MODIFY COLUMN `dst_username`   varchar(50)   DEFAULT NULL COMMENT '目标账号快照 (必填缺失的 INVALID 行为空)',
  MODIFY COLUMN `dst_path`       varchar(1024) DEFAULT NULL COMMENT '文件=完整路径含文件名; 目录=目标父目录 (必填缺失的 INVALID 行为空)',
  MODIFY COLUMN `exist_policy`   varchar(24)   DEFAULT NULL COMMENT 'SKIP/OVERWRITE/BACKUP_OVERWRITE (下拉非法/缺失的 INVALID 行为空; DIR 行禁止 OVERWRITE)';
