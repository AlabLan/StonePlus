-- V19: 进程特征匹配 v2 — 排除特征 + 工作目录特征 (2026-09-22)
-- 配套代码: ProcessManaged.excludePatternsJson / cwdPattern;
-- ProcessPatternSpec(includes, excludes, cwdPattern) 三组特征统一组装.
--
-- 设计要点 (与用户确认的定稿):
--   1) 包含特征 (match_patterns) 不动, 语义不变: 链式 grep AND, 必填;
--   2) 排除特征 (exclude_patterns): 可空 JSON 数组 — 必须全部"不含", 参与远端 grep -v 链,
--      与包含特征镜像; NULL = 未配置;
--   3) 工作目录特征 (cwd_pattern): 可空单值 — 进程真实工作目录 (readlink /proc/<pid>/cwd)
--      等于配置目录或位于其下 (前缀目录语义); Java 侧后过滤, 不进 grep 链 (ps 的 cwd 列不可靠);
--      单值刻意不做多值 — 不同目录即不同服务.
--   存量数据: 两列全部 NULL, 语义 = 未配置, 匹配行为与 v1 完全一致 (零迁移成本).

ALTER TABLE process_managed
    ADD COLUMN `exclude_patterns` json DEFAULT NULL
        COMMENT '排除特征 JSON 数组 (必须全部不含, 参与远端 grep -v 链; NULL=未配置)'
        AFTER `match_patterns`;

ALTER TABLE process_managed
    ADD COLUMN `cwd_pattern` varchar(512) DEFAULT NULL
        COMMENT '工作目录特征 (单值; 进程真实工作目录等于该目录或位于其下; NULL=未配置)'
        AFTER `exclude_patterns`;
