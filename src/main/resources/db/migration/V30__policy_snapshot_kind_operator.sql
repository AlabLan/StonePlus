-- Policy Inspector PV12: 快照类型/操作者入库
-- kind: 前端徽标/过滤不再靠 name 前缀硬猜; operator: 历史快照操作者此前丢失 (只能跨表对审计)
ALTER TABLE sys_policy_snapshot
    ADD COLUMN kind     varchar(24) NOT NULL DEFAULT 'PUBLISH_HEAD' COMMENT '快照类型: AUTO_PRE_PUBLISH/PUBLISH_HEAD/MANUAL',
    ADD COLUMN operator varchar(64) DEFAULT NULL COMMENT '操作者 (PUBLISH 审计回填, 推不出留空)';

-- 存量回填 (幂等可被 Flyway 单次语义保证): kind 按 name 前缀判定
UPDATE sys_policy_snapshot SET kind = 'AUTO_PRE_PUBLISH' WHERE name LIKE 'auto-pre-publish-%';

-- operator 从 sys_policy_change_log (PUBLISH 审计, snapshot_id 关联) 尽力回填, 推不出的留 NULL
UPDATE sys_policy_snapshot s
    JOIN sys_policy_change_log c ON c.snapshot_id = s.id AND c.change_type = 'PUBLISH'
    SET s.operator = c.operator;
