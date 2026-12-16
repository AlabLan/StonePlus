-- V14: 进程身份不变量回填 (v3, 2026-09-09)
-- 不变量: 只有 ACTIVE (运行中) 才持有进程身份 — 身份字段描述 "当前 main_pid 指向的进程".
-- v2 语义在停止/判死时保留身份作 "上次运行快照", 残留的旧 start_time 会让探活身份比对
-- 误判漂移 (假重绑 / 误转 UNTRACKED); v3 起离开 ACTIVE 一律清空, 此处回填存量数据.
--
-- 配套代码: ProcessManaged 身份字段 updateStrategy=ALWAYS +
-- ProcessManagedServiceImpl.clearIdentity / clearProcessIdentity.

-- 1) 漂移重绑计数清零 (全表): v3 语义 = 当前进程任期内的自动重绑次数,
--    v2 的历史累计值在新语义下无意义, 统一从零起算 (下一次探活漂移重绑起重新累计).
UPDATE process_managed
SET last_restart_at   = NULL,
    last_restart_count = 0;

-- 2) 非运行态清空身份字段: STOPPED / FAILED / UNTRACKED / DRAFT / READY 均不持有身份.
--    ACTIVE 行保留 (身份与当前 main_pid 对应; 个别换绑残留由下一轮探活 ALIVE 全量刷新自愈).
UPDATE process_managed
SET process_user       = NULL,
    process_cwd        = NULL,
    process_start_time = NULL,
    pinned_cmdline     = NULL,
    listening_ports    = NULL
WHERE business_state <> 'ACTIVE';
