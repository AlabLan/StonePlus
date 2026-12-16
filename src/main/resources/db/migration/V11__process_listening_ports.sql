-- ============================================================
-- StonePlus 进程纳管: 监听端口采集 (process_managed.listening_ports)
-- 版本: V11
-- 数据库: MySQL 8.0+
--
-- 用途:
--   为 process_managed 增加"进程 TCP 监听端口"列 — 绑定 PID / 启动自动绑定 /
--   探活 (ALIVE·REBIND) 时用 `ss -ltnp` 采集, 仅作展示 (与 process_cwd 同模式),
--   **不参与**探活身份比对 / 自动重绑判定 (判定只依赖 start_time/user + 候选唯一性).
--
-- 设计:
--   1. json 可空列: NULL = 未采集/未知 (ss 缺失 / 查询失败), "[]" = 进程存活但无可见监听,
--      "[8080,9090]" = 监听端口列表 — 三态语义由 Java 端 Service 层维护
--   2. stop / 探活失败时保留旧值作"上次运行快照" (与 process_user/cwd 语义一致), 不清空
--   3. 无外键 / 无 DEFAULT, 与 V7 设计原则一致
-- ============================================================

SET NAMES utf8mb4;

ALTER TABLE `process_managed`
    ADD COLUMN `listening_ports` json DEFAULT NULL
        COMMENT '进程 TCP 监听端口 (JSON 数组, e.g. [8080,9090]; NULL=未采集/未知, "[]"=无监听; 仅展示不参与判定)' AFTER `pinned_cmdline`;
