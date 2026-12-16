package io.github.alablan.stoneplus.restart.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.restart.enums.RestartBatchStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 重启 - 重启单元批次 (V39, SPEC_RESTART §3.1) — 批 = 服务集×集群, 镜像
 * {@code ReleaseBatch} (去 gate 列, 批间无闸门).
 * <p>
 * uk(restart_id, seq) 批序唯一; 批间无闸门 (单元间并行推进). 写入模型镜像
 * file-dist: 创建时批量 INSERT (显式 setCreateTime, 自定义 batchInsert 不走
 * AuditFillHandler), 执行中由任务协调者单写者 UPDATE. 取消时未跑到的整批 → SKIPPED.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("restart_batch")
public class RestartBatch extends CreateOnlyBaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> restart_task.id */
    @TableField("restart_id")
    private String restartId;

    /** 批次序号, 从 1 起 */
    @TableField("seq")
    private Integer seq;

    /** 批名 (集群名 / 「未分组」) */
    @TableField("name")
    private String name;

    @TableField("item_count")
    private Integer itemCount;

    @TableField("status")
    private RestartBatchStatus status;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;
}
