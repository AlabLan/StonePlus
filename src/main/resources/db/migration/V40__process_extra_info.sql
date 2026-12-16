-- ============================================================
-- StonePlus 进程扩展信息采集 (process extra info) — 展示专用
-- 版本: V40
-- 数据库: MySQL 8.0+ / OceanBase (MySQL 协议)
-- 字符集: utf8mb4
--
-- 用途:
--   进程纳管详情页的扩展信息快照 (processDetailCollect op 落库):
--   进程画像 (status/stat//proc 直读: 状态/线程/内存/峰值/swap/exe/fd/io/cgroup)
--   + 主机画像 (load/CPU/mem/swap/部署盘/inode/uptime)
--   + 环境变量 (key 名单脱敏后落库).
--
-- 展示专用, 不参与任何业务判定:
--   与 process_managed 的 5 身份字段 (fillIdentity/clearIdentity 生命周期) 完全解耦 —
--   本表只被 processDetailCollect op / collect-detail 同步端点写, 详情读端点读.
--   进程删除时由业务层级联清理 (与 host/account 级联同模式).
--
-- 独立成表而非 process_managed 加列的原因 (2026-11-28 定稿):
--   1. OB 上频繁 UPDATE 带 MEDIUMTEXT 的行有 LOB 写放大, 纳管主表是热表
--      (分页 JSON 函数过滤 + 批量操作乐观锁高频更新), 大 LOB 周期重写隔离到冷表;
--   2. 分页 SELECT * 不被大字段拖累 (扩展信息只在详情/采集路径查);
--   3. 纳管主表零 ALTER — 回滚 = 删表.
--
-- 设计原则 (与 V1-V39 一致):
--   1. 无外键约束, 级联删除在 @Transactional 业务层手工保证
--   2. NOT NULL datetime 列不设 DB DEFAULT, 强制 Java 端 AuditFillHandler 显式填值
--   3. process_id 用 varchar(32) 对齐 process_managed.id 列宽 (V7/V31/V36/V39 先例)
--   4. 不写 ENGINE=InnoDB (OceanBase 不认, V36/V35/V39 先例)
--   5. extra_info_json 用 mediumtext 而非 text/json: 单条快照含环境变量,
--      最坏可达几十 KB (大 JAVA_OPTS), TEXT 64KB 有 V34 task.config_json 溢出前科;
--      Java 侧另有双保险丝 (单 env value 2KB / 整 JSON 256KB 截断标记), 不赌 DB 类型上限
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============== process_extra_info 扩展信息快照 (1:1 纳管) ==============

DROP TABLE IF EXISTS `process_extra_info`;
CREATE TABLE `process_extra_info` (
  `id`               varchar(20)   NOT NULL                            COMMENT '雪花 ID',
  `process_id`       varchar(32)   NOT NULL                            COMMENT '逻辑外键 -> process_managed.id',
  `extra_info_json`  mediumtext    DEFAULT NULL                        COMMENT '扩展信息快照 JSON (ProcessDetailSnapshot: collectedAt/pid/process/host/env/diff)',
  `collected_at`     datetime      DEFAULT NULL                        COMMENT '最近采集时刻 UTC (与 JSON 内 collectedAt 同源冗余列, 免解析即可展示/排序)',
  `version`          int           NOT NULL DEFAULT 1                  COMMENT '乐观锁 (BaseEntity.version)',
  `create_time`      datetime      NOT NULL                            COMMENT '创建时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `update_time`      datetime      NOT NULL                            COMMENT '最近更新时刻 UTC (无 DEFAULT, 必须由 Java 端 AuditFillHandler 显式填值)',
  `create_by`        varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 恒填 system',
  `update_by`        varchar(50)   DEFAULT NULL                        COMMENT '审计字段, AuditFillHandler 恒填 system',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_id` (`process_id`)                            COMMENT '1:1 纳管, 周期采集按 process_id upsert 覆盖'
) DEFAULT CHARSET=utf8mb4 COMMENT='进程扩展信息快照 (展示专用, 不参与判定; 1:1 纳管)';

SET FOREIGN_KEY_CHECKS = 1;
