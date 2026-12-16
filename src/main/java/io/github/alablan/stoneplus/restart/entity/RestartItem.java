package io.github.alablan.stoneplus.restart.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.restart.enums.RestartItemStage;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 重启 - 实例行状态机 (V39, SPEC_RESTART §3.2): 快照冻结 + 三阶段全景.
 * <p>
 * uk(restart_id, process_id) 单张重启单内实例不重复. 提交时刻实况冻结
 * (host/account/ip/username/deploy_path — I7 同款): 拓扑/主机后续变化不影响
 * 在途单, IP/用户名快照列冗余存储的动机与 {@code ReleaseItem} 相同.
 * <p>
 * 与 {@code ReleaseItem} 的列差: 无 placement/resolved/备份/after_snapshot/
 * 版本链 (from/to)/bytes_transferred — 重启不动远端任何文件. error_category
 * 复用发版 {@link ReleaseErrorCategory} (重启失败面是其子集: 无 RESOLVE/
 * TRANSFER/BACKUP/REPLACE 类).
 * <p>
 * 写入模型镜像 {@code ReleaseItem}: 创建时批量 INSERT (显式 setCreateTime —
 * 自定义 batchInsert 不走 AuditFillHandler), 执行中行 runner 单写者逐行 UPDATE,
 * 终态一次性写 command_log/duration_ms.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("restart_item")
public class RestartItem extends CreateOnlyBaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> restart_task.id */
    @TableField("restart_id")
    private String restartId;

    /** 逻辑外键 -> restart_batch.id */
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

    /** 部署路径快照 (V31 不可变, 冗余存储免联表; 仅展示用, 重启不落位文件) */
    @TableField("deploy_path")
    private String deployPath;

    @TableField("service_id")
    private String serviceId;

    /** 提交时所在集群名数组 JSON 串 (审计展示用); 序列化由 Service 层 JsonUtils 完成 */
    @TableField("cluster_names_json")
    private String clusterNamesJson;

    // ---- 状态机 ----

    @TableField("status")
    private RestartItemStatus status;

    /** 当前阶段 (RUNNING 时展示用) */
    @TableField("stage")
    private RestartItemStage stage;

    /** 失败阶段 */
    @TableField("fail_stage")
    private RestartItemStage failStage;

    @TableField("error_category")
    private ReleaseErrorCategory errorCategory;

    /** 用户可读文案 (不含堆栈细节) */
    @TableField("error_message")
    private String errorMessage;

    /** 阶段全景 JSON 串 ({stage:{status,startedAt,finishedAt}}; 阶段边界落库, 详情页胶囊链数据源) */
    @TableField("stage_states_json")
    private String stageStatesJson;

    // ---- 收尾 ----

    /** 命令日志 JSON (行终态一次性写入, ReleaseCommandLog 同构) */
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
