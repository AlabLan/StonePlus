-- V20: 进程纳管允许"无特征草稿" (2026-09-22, v2.3)
-- 配套代码: ProcessManagedCreateRequest.matchPatterns 去掉 @NotEmpty;
-- ProcessManagedServiceImpl.create 空数组归一化为 null + 弱校验 (validateSpecShape).
--
-- 背景: 创建入口放开"至少 1 个包含特征"的强制 — 用户先建草稿, 到详情页「特征匹配」
-- 再实时测试 / 保存 / 绑定。特征列语义不变 (链式 grep AND), 只是把"非空"约束从 DB 层
-- 上移到特征保存入口 (updateMatchPatterns 强校验) 与消费点 (启动 / 绑定进程)。
-- 存量数据: 全部非 NULL, 不受影响 (零迁移成本)。

ALTER TABLE process_managed
    MODIFY COLUMN `match_patterns` json NULL
        COMMENT '特征数组, 链式 grep, AND 关系; v2.3 起可空 (无特征草稿, 启动/绑定前需配置)';
