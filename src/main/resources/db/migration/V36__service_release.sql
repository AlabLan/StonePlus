-- ============================================================
-- StonePlus 服务发版与回滚 (service release & rollback) — v2 包模型
-- 版本: V36
-- 数据库: MySQL 8.0+ / OceanBase (MySQL 协议)
-- 字符集: utf8mb4
--
-- 用途:
--   发版域四表: 制品库 (版本包 artifact, 一个版本 = 一个包, 包内 ≥1 个
--   jar; fatjar 是单文件包特例, 含存量影子入账) / 发布单 (含回滚单,
--   kind=ROLLBACK 与正向共用同一状态机) / 批次 (= 发布单元, 服务集×集群,
--   闸门在批间) / 实例行状态机 (快照冻结 + from→to 版本链).
--   回滚 = 反向发版 (SPEC_RELEASE_ROLLBACK_V2 §0).
--
-- v2 与 v1 的形状差 (SPEC_RELEASE_ROLLBACK_V2 §2):
--   - release_artifact: 单文件列 (file_name/file_size/sha256) 删除,
--     改 file_count/total_size/status(DRAFT|FINALIZED); manifest_json
--     升级为多文件清单 {type:"PACKAGE", files:[{fileName,storePath,sha256,size}]}
--   - release_task: status 扩 DISTRIBUTING/DISTRIBUTED/RESTARTING
--     (v1 的 RUNNING 拆两段); 新增 rolling_interval_seconds / current_phase /
--     stop_mode / stop_observe_seconds (停止策略单级覆盖, NULL=跟随系统默认)
--   - release_item: status 扩 DISTRIBUTED (分发完成待重启静止态);
--     新增 stage_states_json (逐阶段状态+起止时间, 阶段全景数据源)
--
-- 关键不变量 (SPEC_RELEASE_ROLLBACK_V2 §2.4, 承 v1 I1-I9):
--   - uk_service_version: 同服务集版本号唯一 (MySQL 对 NULL 不去重,
--     DRAFT 可空 + finalize 自动生成; 撞号检查应用层 finalize 时兜底)
--   - uk_release_process: 单张发布单内实例不重复 (I2)
--   - 同服务集同时最多一张在途单 (I3) 由应用层查
--     DISTRIBUTING/DISTRIBUTED/RESTARTING/WAIT_GATE/PAUSED 保证,
--     不建 DB 唯一键 (终态单需保留多条历史)
--   - 当前版本 = 该实例最新 SUCCESS release_item 行的 to_version (I4,
--     纯派生, idx_process_status 支撑反查), 不靠 hash 反推
--   - 账本只追加: 漂移/回滚不 UPDATE 历史 item 的 from/to (I5)
--   - 发布单只能引用 FINALIZED 且 file_count ≥ 1 的包 (I10, 应用层)
--   - 重启只能发生在单内全部分发行 TRANSFER 成功之后 (I11, 应用层 CAS)
--
-- 远端标记命名族 (本域独占, 与 file-dist 的 .stoneplus-dist-* 互不相交,
-- 两侧清理逻辑互不误伤):
--   .stoneplus-rel-tmp.{releaseItemId}.{seq}  传输临时文件 (逐文件带序号)
--   .stoneplus-rel-bak.{releaseItemId}/       备份根 (部署路径下)
--
-- 设计原则 (与 V1-V35 一致):
--   1. 无外键约束, 级联删除在 @Transactional 业务层手工保证
--   2. NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端 AuditFillHandler 显式填值
--   3. process_id 用 varchar(32) 对齐 process_managed.id 列宽 (V7/V31/V32 先例)
--   4. 制品业务版本号列名为 artifact_version (非 version) —— version 列已被
--      BaseEntity 乐观锁占用 (全仓库统一语义), 草案的同名列冲突按现实消解
--   5. 不写 ENGINE=InnoDB (2026-11-23): 生产是 OceanBase 三节点 (MySQL 协议兼容),
--      不认 InnoDB 存储引擎 → 建表抛 SQLWarning 1286. V35 首次踩过; 新迁移一律省去引擎子句,
--      用默认引擎, 本地 MySQL 容器同样兼容 (默认即 InnoDB)
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== 1. release_artifact 版本包库 ==============

DROP TABLE IF EXISTS `release_artifact`;
CREATE TABLE `release_artifact` (
  `id`               varchar(20)  NOT NULL,
  `service_id`       varchar(20)  NOT NULL             COMMENT '逻辑外键 -> topo_service.id',
  `artifact_version` varchar(64)  DEFAULT NULL         COMMENT '版本号 (用户可读, 展示与回滚引用的唯一键); NULL=DRAFT 未定稿, finalize 时空则自动生成 {yyyyMMdd-HHmmss}-{聚合指纹前8}',
  `store_path`       varchar(512) DEFAULT NULL         COMMENT '平台侧落盘目录 (包根, 布局 {storePath}/{serviceId}/{artifactId}/); 影子制品为 NULL (无文件)',
  `file_count`       int          NOT NULL DEFAULT 0   COMMENT '包内文件数 (影子=0; finalize 要求 ≥1 否则 30_172)',
  `total_size`       bigint       DEFAULT NULL         COMMENT '包内文件字节合计 (finalize 时汇总; 影子 NULL)',
  `status`           varchar(16)  NOT NULL DEFAULT 'FINALIZED' COMMENT 'DRAFT 建包未定稿 (可追加/删文件) / FINALIZED 已定稿 (只读; 影子与存量入账直接 FINALIZED)',
  `source`           varchar(16)  NOT NULL DEFAULT 'UPLOADED' COMMENT 'UPLOADED 上传 / DISCOVERED 探测发现 / MANUAL 手工登记',
  `manifest_json`    json         DEFAULT NULL         COMMENT '包清单 {type:"PACKAGE", files:[{fileName, storePath, sha256, size}]} (ArtifactFileEntry 形状, 不复用 ReleaseSnapshots.FileEntry); 影子 NULL',
  `remark`           varchar(255) DEFAULT NULL         COMMENT '备注; 影子入账时记探测/登记来源名',
  `version`          int          NOT NULL DEFAULT 1,
  `create_time`      datetime     NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`      datetime     NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`        varchar(50)  DEFAULT NULL,
  `update_by`        varchar(50)  DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_service_version` (`service_id`, `artifact_version`)
) DEFAULT CHARSET=utf8mb4 COMMENT='发版 - 版本包库 (一个版本=一个包, 含存量影子入账)';

-- ============== 2. release_task 发布单 (含回滚单) ==============

DROP TABLE IF EXISTS `release_task`;
CREATE TABLE `release_task` (
  `id`                        varchar(20) NOT NULL,
  `service_id`                varchar(20) NOT NULL           COMMENT '逻辑外键 -> topo_service.id',
  `name`                      varchar(128) DEFAULT NULL      COMMENT '发布单名 (缺省回退 "{version} 发布")',
  `artifact_id`               varchar(20) DEFAULT NULL       COMMENT '目标版本包 (正向 DEPLOY 必填, 创建门保证; kind=ROLLBACK 且全部行 RESTORE_MANIFEST 且 from 未登记时 NULL)',
  `kind`                      varchar(16) NOT NULL DEFAULT 'DEPLOY' COMMENT 'DEPLOY 正向 / ROLLBACK 回滚单',
  `source_release_id`         varchar(20) DEFAULT NULL       COMMENT 'kind=ROLLBACK: 源发布单 id',
  `rolled_back_by`            varchar(20) DEFAULT NULL       COMMENT '被哪张回滚单回滚 (终态徽标, 只写一次)',
  `scope_type`                varchar(16) NOT NULL           COMMENT 'ALL 服务全量 / CLUSTER 发布单元(可多集群) / CUSTOM 子集',
  `scope_json`                json DEFAULT NULL              COMMENT '{clusterIds[]}|{processIds[]} 冻结范围声明',
  `placement_default_json`    json DEFAULT NULL              COMMENT '包级落位默认值随单快照 {targetDirs[] 候选} (逐文件覆盖在 item.placement_json)',
  `batch_count`               int NOT NULL DEFAULT 1,
  `fail_policy`               varchar(16) NOT NULL DEFAULT 'PAUSE'  COMMENT 'PAUSE 批内失败自动暂停 / CONTINUE 继续',
  `verify_probe_count`        int NOT NULL DEFAULT 1         COMMENT 'VERIFY 步骤连续 probe 次数',
  `rolling_interval_seconds`  int NOT NULL DEFAULT 0         COMMENT '批内滚动间隔秒, 合法值 {0,15,30,60,120,300} (应用层 I13 校验); 0=批内并行',
  `stop_mode`                 varchar(16) DEFAULT NULL       COMMENT '停止类型 GRACEFUL 优雅 / FORCE 强杀; NULL=跟随系统默认(优雅, force=false)',
  `stop_observe_seconds`      int DEFAULT NULL               COMMENT '停止后观察窗秒 0=单轮裁决 / 1-120=自定义; NULL=跟随 stone-plus.process.stop-observe-seconds',
  `current_phase`             varchar(16) DEFAULT NULL       COMMENT '当前相位 DISTRIBUTION / RESTART (列表筛选与总进度带数据源; DISTRIBUTED/终态单保留最后相位)',
  `status`                    varchar(16) NOT NULL DEFAULT 'DRAFT'
                               COMMENT 'DRAFT/DISTRIBUTING/DISTRIBUTED/RESTARTING/WAIT_GATE/PAUSED/SUCCESS/PARTIAL/FAILED/CANCELLED',
  `resolve_status`            varchar(16) NOT NULL DEFAULT 'RESOLVED' COMMENT 'RESOLVED 冻结时终解析通过 / STALE 检测到漂移待重解析',
  `total_count`               int NOT NULL DEFAULT 0,
  `success_count`             int NOT NULL DEFAULT 0,
  `failed_count`              int NOT NULL DEFAULT 0,
  `skipped_count`             int NOT NULL DEFAULT 0,
  `cancelled_count`           int NOT NULL DEFAULT 0,
  `error_message`             varchar(500) DEFAULT NULL,
  `started_at`                datetime DEFAULT NULL,
  `finished_at`               datetime DEFAULT NULL,
  `duration_ms`               bigint DEFAULT NULL,
  `operator`                  varchar(50) DEFAULT NULL,
  `version`                   int NOT NULL DEFAULT 1,
  `create_time`               datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`               datetime NOT NULL COMMENT '最近更新时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`                 varchar(50) DEFAULT NULL,
  `update_by`                 varchar(50) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_service_id` (`service_id`),
  KEY `idx_status` (`status`)
) DEFAULT CHARSET=utf8mb4 COMMENT='发版 - 发布单 (含回滚单; 同服务集在途互斥; 两阶段 distribute/restart)';

-- ============== 3. release_batch 发布单元批次 ==============

DROP TABLE IF EXISTS `release_batch`;
CREATE TABLE `release_batch` (
  `id`          varchar(20) NOT NULL,
  `release_id`  varchar(20) NOT NULL                  COMMENT '逻辑外键 -> release_task.id',
  `seq`         int NOT NULL                          COMMENT '批次序号, 从 1 起',
  `name`        varchar(64) DEFAULT NULL              COMMENT '批名 = 集群名 (发布单元自动划分; 「未分组」收留无集群实例)',
  `item_count`  int NOT NULL DEFAULT 0,
  `gate`        varchar(8) NOT NULL DEFAULT 'MANUAL'  COMMENT 'MANUAL 人工闸门 (金丝雀单元先行等顺序控制) / AUTO 自动续批',
  `status`      varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/WAIT_GATE/DONE/FAILED/SKIPPED',
  `started_at`  datetime DEFAULT NULL,
  `finished_at` datetime DEFAULT NULL,
  `create_time` datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_release_seq` (`release_id`, `seq`),
  KEY `idx_release_status` (`release_id`, `status`)
) DEFAULT CHARSET=utf8mb4 COMMENT='发版 - 发布单元批次 (服务集×集群自动划分, 闸门在批间)';

-- ============== 4. release_item 实例行状态机 ==============

DROP TABLE IF EXISTS `release_item`;
CREATE TABLE `release_item` (
  `id`                   varchar(20) NOT NULL,
  `release_id`           varchar(20) NOT NULL                COMMENT '逻辑外键 -> release_task.id',
  `batch_id`             varchar(20) NOT NULL                COMMENT '逻辑外键 -> release_batch.id',
  `row_num`              int NOT NULL,
  `process_id`           varchar(32) NOT NULL                COMMENT '逻辑外键 -> process_managed.id (V31 锚点)',
  -- ---- 冻结快照 (提交时刻实况; 拓扑/主机后续变化不影响在途单) ----
  `host_id`              varchar(20) NOT NULL,
  `account_id`           varchar(20) NOT NULL,
  `ip`                   varchar(64) NOT NULL,
  `username`             varchar(64) NOT NULL,
  `deploy_path`          varchar(512) NOT NULL,
  `service_id`           varchar(20) NOT NULL,
  `cluster_names_json`   json DEFAULT NULL                   COMMENT '提交时所在集群名数组 (审计展示用)',
  -- ---- 落位计划与解析 (v2 逐文件) ----
  `placement_json`       json NOT NULL                       COMMENT '冻结的落位计划: {files:[{artifactFile 包内文件名, targetDir 候选|显式, patterns[], confirmedFiles[]}]}; action 统一 REPLACE_FILE (正向) / RESTORE_MANIFEST (回滚), 不再逐行存',
  `resolved_json`        json DEFAULT NULL                   COMMENT '执行时 RESOLVE 实况: 逐文件 {artifactFile, targetDir, hits[], 警告} + 验账比对',
  -- ---- 版本链 ----
  `from_artifact_id`     varchar(20) DEFAULT NULL            COMMENT '发布前版本包 (NULL=未登记且无备份)',
  `from_version`         varchar(64) DEFAULT NULL            COMMENT '冗余显示列, 与 from_artifact_id 同源',
  `to_artifact_id`       varchar(20) DEFAULT NULL            COMMENT '目标版本包 (RESTORE_MANIFEST 回退至未登记时 NULL, V37 契约)',
  `to_version`           varchar(64) DEFAULT NULL            COMMENT '目标版本 (RESTORE_MANIFEST 回退至未登记时 NULL)',
  -- ---- 状态机 (v2 两阶段) ----
  `status`               varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DISTRIBUTED/SUCCESS/FAILED/SKIPPED/CANCELLED; DISTRIBUTED=分发完成待重启静止态',
  `stage`                varchar(16) DEFAULT NULL            COMMENT 'RESOLVE/TRANSFER/STOP/BACKUP/REPLACE/START/VERIFY (当前阶段)',
  `fail_stage`           varchar(16) DEFAULT NULL,
  `error_category`       varchar(32) DEFAULT NULL            COMMENT 'ReleaseErrorCategory (SPEC_RELEASE_ROLLBACK §9.3)',
  `error_message`        varchar(1000) DEFAULT NULL,
  -- ---- 阶段全景 (v2 新增) ----
  `stage_states_json`    json DEFAULT NULL                   COMMENT '{"RESOLVE":{status,startedAt,finishedAt},...} 逐阶段状态+起止时间 (行执行器阶段边界落库; 详情页阶段胶囊链数据源)',
  -- ---- 传输与备份 ----
  `bytes_transferred`    bigint NOT NULL DEFAULT 0,
  `backup_root`          varchar(512) DEFAULT NULL           COMMENT '{deploy_path}/.stoneplus-rel-bak/{itemId}/',
  `backup_manifest_json` json DEFAULT NULL                   COMMENT '[{path 原相对路径, bakPath, sha256, size}] 原名记账',
  `after_snapshot_json`  json DEFAULT NULL                   COMMENT '落位完成实况 (全文件清单+size+mtime) — 下次 RESOLVE 验账基线',
  `command_log`          mediumtext NULL                     COMMENT '命令日志 JSON (行终态一次性写入, 与 file_dist_item.command_log 同构)',
  `duration_ms`          bigint DEFAULT NULL,
  `started_at`           datetime DEFAULT NULL,
  `finished_at`          datetime DEFAULT NULL,
  `create_time`          datetime NOT NULL COMMENT '创建时刻, UTC 时间字面量 (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_release_process` (`release_id`, `process_id`),
  KEY `idx_batch` (`batch_id`),
  KEY `idx_process_status` (`process_id`, `status`) COMMENT '当前版本反查: 最新 SUCCESS 行 (I4 派生)'
) DEFAULT CHARSET=utf8mb4 COMMENT='发版 - 实例行状态机 (快照冻结 + from→to 版本链 + 阶段全景)';

SET FOREIGN_KEY_CHECKS = 1;
