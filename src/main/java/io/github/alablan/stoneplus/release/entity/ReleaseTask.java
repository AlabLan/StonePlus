package io.github.alablan.stoneplus.release.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleasePhase;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 发版 - 发布单 (V36 v2, SPEC_RELEASE_ROLLBACK_V2 §2.2/§5.1), 含回滚单
 * (kind=ROLLBACK 与正向共用同一状态机, 不另设回滚通道).
 * <p>
 * v2 两段式: 创建即冻结 (DRAFT, scope/placement 快照列定格 — I7) →
 * 用户点「分发文件」(CAS DRAFT→DISTRIBUTING, 完成后 DISTRIBUTED) →
 * 用户点「开始重启」(CAS DISTRIBUTED→RESTARTING) → 批循环 → 终态.
 * 同服务集在途互斥 (I3): status ∈ {DISTRIBUTING, DISTRIBUTED, RESTARTING,
 * 在途态} 的单同时最多一张, 应用层双时点 (创建/分发) 校验,
 * 不靠 DB 唯一键.
 * <p>
 * 计数列 (total/success/failed/skipped/cancelled) 是执行期实时行表计数,
 * 不读快照 (镜像 file-dist 四道门). 账本只追加 (I5): rolled_back_by 只写一次.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("release_task")
public class ReleaseTask extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> topo_service.id */
    @TableField("service_id")
    private String serviceId;

    /** 发布单名 (缺省回退 "{version} 发布") */
    @TableField("name")
    private String name;

    /** 目标版本包 (kind=ROLLBACK 时=回退目标包, 可为影子) */
    @TableField("artifact_id")
    private String artifactId;

    /** DEPLOY 正向 / ROLLBACK 回滚单 */
    @TableField("kind")
    private ReleaseTaskKind kind;

    /** kind=ROLLBACK: 源发布单 id */
    @TableField("source_release_id")
    private String sourceReleaseId;

    /** 被哪张回滚单回滚 (终态徽标, 只写一次) */
    @TableField("rolled_back_by")
    private String rolledBackBy;

    /** ALL 服务全量 / CLUSTER 发布单元 / CUSTOM 子集 */
    @TableField("scope_type")
    private ReleaseScopeType scopeType;

    /** 冻结范围声明 JSON 串 ({clusterIds[]}|{processIds[]}); 序列化由 Service 层 JsonUtils 完成 */
    @TableField("scope_json")
    private String scopeJson;

    /** 服务集级落位默认值随单快照 JSON 串 ({targetDirs[] 候选}; 逐文件覆盖在 item.placement_json) */
    @TableField("placement_default_json")
    private String placementDefaultJson;

    @TableField("batch_count")
    private Integer batchCount;

    /** VERIFY 步骤连续 probe 次数 */
    @TableField("verify_probe_count")
    private Integer verifyProbeCount;

    /** 批内滚动间隔秒 ∈ {0,15,30,60,120,300} (I13 应用层校验); 0=批内并行 */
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

    /** 当前相位 DISTRIBUTION / RESTART (列表筛选与总进度带数据源) */
    @TableField("current_phase")
    private ReleasePhase currentPhase;

    @TableField("status")
    private ReleaseTaskStatus status;

    /** RESOLVED 冻结时终解析通过 / STALE 检测到漂移待重解析 (仅展示态, 字面量) */
    @TableField("resolve_status")
    private String resolveStatus;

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
