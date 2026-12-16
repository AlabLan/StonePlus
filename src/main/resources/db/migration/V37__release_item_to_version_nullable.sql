-- V37 (v2 重写): release_item.to_artifact_id / to_version 放宽为可空
-- 背景: RESTORE_MANIFEST 回滚行的 to = 源.from; 源.from 为「未登记」(无账本、
-- 仅备份 manifest) 时 to 两列无值可填。行执行器已按 to_artifact_id IS NULL
-- 分支处理 restore 行, 本迁移把 DDL 对齐到该契约。
-- 正向 DEPLOY 行不受影响: 应用层创建冻结时包引用必填 (30_160/30_170 前置), to 两列恒非空。
-- I4 台账口径: 回退至未登记的 restore 行 SUCCESS 后, to_version IS NULL →
-- current-versions 反查跳过该行 (前端显示「未登记」), 不误报被回滚掉的新版本。
-- 注: v2 已把两列可空直接合入 V36 建表, 本文件保留占位 (版本号让号历史见 git 0ff18b6),
--     防止已按旧号执行过的环境 flyway 校验缺号。

SELECT 'V37 merged into V36 (v2 package model)' AS note;
