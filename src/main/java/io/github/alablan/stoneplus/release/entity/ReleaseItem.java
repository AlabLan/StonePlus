package io.github.alablan.stoneplus.release.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 发版 - 实例行状态机 (V36 v2, SPEC_RELEASE_ROLLBACK_V2 §2.3):
 * 快照冻结 + from→to 版本链 + 阶段全景.
 * <p>
 * uk(release_id, process_id) 单张发布单内实例不重复 (I2). 提交时刻实况冻结
 * (host/account/ip/username/deploy_path + placement_json — I7): 拓扑/主机后续变化
 * 不影响在途单, IP/用户名快照列冗余存储的动机与 {@code FileDistItem} 相同
 * (行详情免联表, 主机删除后结果仍可读).
 * <p>
 * 版本账本 (I4/I5): 当前版本 = 该实例最新 SUCCESS 行的 to_version (账本只追加,
 * 漂移/回滚不 UPDATE 历史行的 from/to; idx_process_status 支撑反查).
 * <p>
 * 写入模型镜像 {@code FileDistItem}: 创建时批量 INSERT (显式 setCreateTime —
 * 自定义 batchInsert 不走 AuditFillHandler), 执行中行 runner 单写者逐行 UPDATE,
 * 终态一次性写 command_log/duration_ms.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("release_item")
public class ReleaseItem extends CreateOnlyBaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> release_task.id */
    @TableField("release_id")
    private String releaseId;

    /** 逻辑外键 -> release_batch.id */
    @TableField("batch_id")
    private String batchId;

    /** 行号 (展示定位) */
    @TableField("row_num")
    private Integer rowNum;

    /** 逻辑外键 -> process_managed.id (V31 不可变锚点) */
    @TableField("process_id")
    private String processId;

    // ---- 冻结快照 (提交时刻实况) ----

    @TableField("host_id")
    private String hostId;

    @TableField("account_id")
    private String accountId;

    /** 目标主机 IP 快照 */
    @TableField("ip")
    private String ip;

    /** 目标账号快照 */
    @TableField("username")
    private String username;

    /** 部署路径快照 (V31 不可变, 冗余存储免联表) */
    @TableField("deploy_path")
    private String deployPath;

    @TableField("service_id")
    private String serviceId;

    /** 提交时所在集群名数组 JSON 串 (审计展示用); 序列化由 Service 层 JsonUtils 完成 */
    @TableField("cluster_names_json")
    private String clusterNamesJson;

    // ---- 落位计划与解析 ----

    /** 冻结的落位计划 JSON 串 (v2 逐文件): {files:[{artifactFile, targetDir, patterns[], confirmedFiles[]}]}; 创建时定格, 执行只读 (I7) */
    @TableField("placement_json")
    private String placementJson;

    /** 执行时 RESOLVE 实况 JSON 串 (逐文件 {artifactFile, targetDir, hits[], 警告} + 验账比对) */
    @TableField("resolved_json")
    private String resolvedJson;

    // ---- 版本链 ----

    /** 发布前版本制品 (NULL=未登记且无备份) */
    @TableField("from_artifact_id")
    private String fromArtifactId;

    /** 冗余显示列, 与 from_artifact_id 同源 */
    @TableField("from_version")
    private String fromVersion;

    @TableField("to_artifact_id")
    private String toArtifactId;

    @TableField("to_version")
    private String toVersion;

    // ---- 状态机 ----

    @TableField("status")
    private ReleaseItemStatus status;

    /** 当前阶段 (RUNNING 时展示用) */
    @TableField("stage")
    private ReleaseItemStage stage;

    /** 失败阶段 (回滚候选判定: fail_stage ∈ FILE_TOUCHED_STAGES 即目标文件已动 → 可回滚, 机械回放语义) */
    @TableField("fail_stage")
    private ReleaseItemStage failStage;

    @TableField("error_category")
    private ReleaseErrorCategory errorCategory;

    /** 用户可读文案 (不含堆栈细节) */
    @TableField("error_message")
    private String errorMessage;

    /** 阶段全景 JSON 串 ({stage:{status,startedAt,finishedAt}}; 阶段边界落库, 详情页胶囊链数据源) */
    @TableField("stage_states_json")
    private String stageStatesJson;

    // ---- 传输与备份 ----

    /** TRANSFER 阶段节流回写, 进度分子 */
    @TableField("bytes_transferred")
    private Long bytesTransferred;

    /** 备份根 {deploy_path}/.stoneplus-rel-bak/{itemId}/ (命名族 .stoneplus-rel-*, 与 file-dist 互不相交) */
    @TableField("backup_root")
    private String backupRoot;

    /** 备份清单 JSON 串 [{path 原相对路径, bakPath, sha256, size}] 原名记账 (D8, 回滚记账与恢复依据) */
    @TableField("backup_manifest_json")
    private String backupManifestJson;

    /** 落位完成实况 JSON 串 (清单+size+mtime) — 下次 RESOLVE 验账基线 */
    @TableField("after_snapshot_json")
    private String afterSnapshotJson;

    /** 命令日志 JSON (行终态一次性写入, ReleaseCommandLog: USER 脱敏 / PLATFORM 不脱敏 / 8KB 截断) */
    @TableField("command_log")
    private String commandLog;

    /** 行耗时 (毫秒) */
    @TableField("duration_ms")
    private Long durationMs;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;
}
