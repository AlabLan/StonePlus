-- V15: 进程纳管调试启动标记 + 最近探活时间 (2026-09-10)
-- 配套代码: ProcessManaged.debugRunning / lastHealthCheckAt (均 FieldStrategy.ALWAYS).

-- 1) debug_running (三态, 对齐 systemd last_sync_success 模式):
--    NULL = 非平台启动 (confirm-bind 强绑 / 守护拉起, 启动方式未知);
--    false = 正常启动 (stdout/stderr 丢弃);
--    true = 调试启动 (输出重定向到部署目录 .stoneplus-debug-start.log, 覆盖写),
--           前端据此展示 DEBUG 徽标 + banner 提醒「排障完成后恢复正常启动」.
--    生命周期挂 v3 任期不变量: 进入 ACTIVE 由启动链路按模式写入, 离开 ACTIVE 清空;
--    探活 ALIVE 刷新身份与 REBIND 换绑不碰.
--    存量数据: 全部置 NULL (启动方式不可考, 与 v3 强绑前"平台是否拉起过"语义一致的保守取值).
ALTER TABLE process_managed
    ADD COLUMN `debug_running` boolean DEFAULT NULL
        COMMENT '当前运行进程是否以调试模式启动 (NULL=非平台启动/false=正常/true=调试, 输出重定向到部署目录 .stoneplus-debug-start.log)'
        AFTER `last_restart_count`;

-- 2) last_health_check_at (对齐 systemd last_sync_at 语义):
--    最近一次真正执行探测并拿到结论的时刻 — ALIVE/REBIND/FAILED/DRIFT_MULTI 均刷新;
--    SSH 层失败 (拿不到答案) 与 SKIPPED 不刷新. 手动与定时探活共用 applyHealthCheck* 写库.
ALTER TABLE process_managed
    ADD COLUMN `last_health_check_at` datetime DEFAULT NULL
        COMMENT '最近一次探活执行时刻 UTC (拿到结论才刷新, SSH 层失败与 SKIPPED 不刷新)'
        AFTER `debug_running`;
