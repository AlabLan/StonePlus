package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 服务纳管批量导入每行结果.
 * <p>
 * 行状态集刻意与账号导入 ({@code ImportRowStatus}) 不同: 无 OVERWRITTEN —
 * 同主机同账号下同名服务一律 SKIPPED 不覆盖 (2026-10-10 设计决策; V26 唯一域收窄).
 * <p>
 * {@code bindTaskId} / {@code autoMatch} 为二期「批量特征匹配+绑定」预留
 * (一期恒 NULL/0), 建列避免二次迁移.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_import_row")
public class ProcessImportRow extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> process_import_task.id */
    @TableField("task_id")
    private String taskId;

    @TableField("row_num")
    private Integer rowNum;

    @TableField("ip")
    private String ip;

    @TableField("username")
    private String username;

    @TableField("service_name")
    private String serviceName;

    /** 解析后的入口模式 (非法值行失败, 不落库) */
    @TableField("entry_mode")
    private ProcessEntryMode entryMode;

    @TableField("status")
    private ProcessImportRowStatus status;

    /** 失败原因 (含下一步指引, e.g. 「主机不存在, 请先在主机管理创建该 IP」) */
    @TableField("error_message")
    private String errorMessage;

    /** 创建成功但有说明 (标签自动创建 / 标签绑定失败降级等) */
    @TableField("warning_message")
    private String warningMessage;

    /** 按 IP 解析到的 host.id (解析成功即回填, 含 SKIPPED 行 — 便于结果页定位) */
    @TableField("host_id")
    private String hostId;

    /** 按 ip+username 解析到的 host_account.id */
    @TableField("account_id")
    private String accountId;

    /** 成功后回填 process_managed.id (前端渲染跳服务详情链接) */
    @TableField("process_id")
    private String processId;

    /** 自动绑定任务 task.id (二期写入, 一期恒 NULL) */
    @TableField("bind_task_id")
    private String bindTaskId;

    /** 该行是否参与自动匹配 (二期写入, 一期恒 0) */
    @TableField("auto_match")
    private Boolean autoMatch;
}
