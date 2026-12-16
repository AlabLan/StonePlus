-- =====================================================================
-- V24: file_dist_task 增加用户可读任务名称 (选填)
--
-- 动机: 用户用同一个 Excel 文件创建多个任务时无法区分 — upload_file_name
-- 是审计线索 (原始文件名), task_name 是用户给任务起的名字 (列表/详情标题展示).
-- 选填: NULL 时前端回退展示 upload_file_name.
-- =====================================================================

ALTER TABLE `file_dist_task`
  ADD COLUMN `task_name` varchar(128) DEFAULT NULL COMMENT '用户可读任务名称 (选填, 上传时填写; 覆盖重传可改名)' AFTER `upload_file_name`;
