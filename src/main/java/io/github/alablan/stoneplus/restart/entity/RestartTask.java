package io.github.alablan.stoneplus.restart.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 重启 - 重启单 (V39, SPEC_RESTART §3.1) — 发版重启段的独立复刻.
 * <p>
 * 创建即冻结 (DRAFT, scope 快照列定格) → 用户点「开始重启」(CAS DRAFT→RUNNING)
 * → 批循环 → 终态. 与发布单互斥 (I3-R): 同服务集在途发布单/重启单任意一张存在
 * 时拒绝创建/启动, 双向校验 (创建+启动双时点), 不靠 DB 唯一键.
 * <p>
 * 不引用制品、无 kind/回滚链/current_phase — 重启不改版本, 不影响 I4 账本.
 * scope_type 复用发版的 {@link ReleaseScopeType} (ALL/CLUSTER/CUSTOM 三档语义
 * 完全一致, 范围解析同源 {@code ReleaseScopeResolver}).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("restart_task")
public class RestartTask extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> topo_service.id */
    @TableField("service_id")
    private String serviceId;

    /** 重启单名 (缺省回退 "{服务集名} 重启") */
    @TableField("name")
    private String name;

    /** ALL 服务全量 / CLUSTER 重启单元 / CUSTOM 子集 (复用发版枚举, 语义同源) */
    @TableField("scope_type")
    private ReleaseScopeType scopeType;

    /** 冻结范围声明 JSON 串 ({clusterIds[]}|{processIds[]}); 序列化由 Service 层 JsonUtils 完成 */
    @TableField("scope_json")
    private String scopeJson;

    @TableField("batch_count")
    private Integer batchCount;

    /** VERIFY 步骤连续 probe 次数 */
    @TableField("verify_probe_count")
    private Integer verifyProbeCount;

    /** 批内滚动间隔秒 ∈ {0,15,30,60,120,300} (应用层校验); 0=批内并行 */
    @TableField("rolling_interval_seconds")
    private Integer rollingIntervalSeconds;

    /** 停止类型 GRACEFUL/FORCE; NULL=跟随系统默认 (优雅) */
    @TableField("stop_mode")
    private ReleaseStopMode stopMode;

    /**
     * 停止后拉起观察窗秒 0=单轮裁决 / 1-120; NULL=跟随
     * stone-plus.process.stop-revive-watch-seconds.
     * (2026-11-27 语义改名 reviveWatch; Java 字段/DB 列名保持 stopObserveSeconds
     * 不动 — 沿用既有列, 避免 DDL 迁移)
     */
    @TableField("stop_observe_seconds")
    private Integer stopObserveSeconds;

    @TableField("status")
    private RestartTaskStatus status;

    @TableField("total_count")
    private Integer totalCount;

    @TableField("success_count")
    private Integer successCount;

    @TableField("failed_count")
    private Integer failedCount;

    @TableField("skipped_count")
    private Integer skippedCount;

    @TableField("cancelled_count")
    private Integer cancelledCount;

    /** 任务级错误 (如"服务重启, 任务中断") */
    @TableField("error_message")
    private String errorMessage;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;

    @TableField("duration_ms")
    private Long durationMs;

    @TableField("operator")
    private String operator;
}
