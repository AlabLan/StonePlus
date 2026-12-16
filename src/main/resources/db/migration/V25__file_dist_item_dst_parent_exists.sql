-- =====================================================================
-- V25: file_dist_item 增加 dst_parent_exists (预检三态的第二维度)
--
-- 动机: 预检的同名结论需要区分三种情况 —
--   1. 同名已存在 (dst_exists=true, 触发"目标已存在时"策略)
--   2. 不存在 (父目录在, dst_exists=false, 策略不触发, 正常落位)
--   3. 父目录都不存在 (dst_parent_exists=false):
--      勾了"目录不存在时创建" → 平台将 mkdir -p, 展示"父目录将创建";
--      没勾 → 行 INVALID, 展示"父目录不存在" (预检发现的问题)
-- 只有 dst_exists 一个布尔时, 情况 2 与 3 在库里无法区分,
-- "父目录将创建 / 父目录不存在"两个事实无处安放。
-- NULL = 未预检 / 同名探测异常 / 行未被本轮预检覆盖。
-- =====================================================================

ALTER TABLE `file_dist_item`
  ADD COLUMN `dst_parent_exists` TINYINT DEFAULT NULL COMMENT '预检发现目标父目录是否存在 (三态展示第二维度; NULL=未判定)' AFTER `dst_exists`;
