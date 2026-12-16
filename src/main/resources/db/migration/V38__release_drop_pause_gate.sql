-- V38: 删除失败暂停与批间闸门列 (2026-11-25 简化拍板)
--
-- 背景: 重启段状态机简化 —
--   1) failPolicy (PAUSE/CONTINUE) 删除: 用户无暂停发版需求, 批内失败不再暂停,
--      直接落 PARTIAL/FAILED 终态 (爆炸半径由滚动 break 收敛到单台), 失败处置 =
--      回滚或重建发布单. PAUSED 状态 / retryFailed / pause 端点一并删除.
--   2) release_batch.gate (AUTO/MANUAL) 删除: v2 批派发是「全部 PENDING 批一次
--      全投批池并行」(单元间并行), MANUAL 闸门的顺序放行语义与该模型天然冲突,
--      收口判定 hasPendingBatch 恒 false — MANUAL 闸门实为死代码, 向导选项
--      「等人工放行」是不兑现的承诺. WAIT_GATE 状态 / proceed 端点一并删除.
-- 注意: V36 建表时 fail_policy NOT NULL DEFAULT 'PAUSE'; 本迁移与代码同分支
-- 上线, 应用侧已不再读写该列.
ALTER TABLE `release_task` DROP COLUMN `fail_policy`;
ALTER TABLE `release_batch` DROP COLUMN `gate`;
