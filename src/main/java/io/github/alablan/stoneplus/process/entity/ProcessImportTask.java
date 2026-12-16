package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;

import java.time.Instant;

/**
 * 服务纳管批量导入任务 (一期: 导入建草稿).
 * <p>
 * 状态机: {@code PENDING -> PROCESSING -> (SUCCESS|PARTIAL|FAILED)},
 * 值集复用 {@link ImportTaskStatus} (与账号导入完全一致; 行状态集不同, 见
 * {@link ProcessImportRowStatus}). 该实体只跟踪导入行的成功/跳过/失败计数.
 * <p>
 * 任务状态更新走自定义 mapper SQL ({@code updateStage1Result}), 不走
 * MyBatis-Plus 的 {@code updateById}, 所以无乐观锁需求.
 * <p>
 * {@code autoMatch} 为二期「批量特征匹配+绑定」预留 (一期恒 0), 建列避免二次迁移.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_import_task")
public class ProcessImportTask extends CreateOnlyBaseEntity {

    @TableField("status")
    private ImportTaskStatus status;

    @TableField("total_rows")
    private Integer totalRows;

    @TableField("success_count")
    private Integer successCount;

    @TableField("skip_count")
    private Integer skipCount;

    @TableField("fail_count")
    private Integer failCount;

    /** 二期「导入后自动特征匹配+绑定」选项快照; 一期恒 0 */
    @TableField("auto_match")
    private Boolean autoMatch;

    @TableField("file_name")
    private String fileName;

    @TableField("operator")
    private String operator;

    @TableField("finished_at")
    private Instant finishedAt;
}
