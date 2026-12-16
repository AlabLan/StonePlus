package io.github.alablan.stoneplus.release.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleaseBatchStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 发版 - 灰度批次 (V34, SPEC_RELEASE_ROLLBACK §3.1).
 * <p>
 * uk(release_id, seq) 批序唯一; 批间无闸门 (单元间并行推进). 写入模型镜像 file-dist: 创建时批量 INSERT (显式 setCreateTime,
 * 自定义 batchInsert 不走 AuditFillHandler), 执行中由任务协调者单写者 UPDATE.
 * 取消时未跑到的整批 → SKIPPED.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("release_batch")
public class ReleaseBatch extends CreateOnlyBaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> release_task.id */
    @TableField("release_id")
    private String releaseId;

    /** 批次序号, 从 1 起 */
    @TableField("seq")
    private Integer seq;

    /** 批名 (如 "金丝雀" / 集群名) */
    @TableField("name")
    private String name;

    @TableField("item_count")
    private Integer itemCount;

    @TableField("status")
    private ReleaseBatchStatus status;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("finished_at")
    private Instant finishedAt;
}
