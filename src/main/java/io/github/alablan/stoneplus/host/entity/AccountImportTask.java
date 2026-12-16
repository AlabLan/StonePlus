package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * 账号批量导入任务.
 * <p>
 * 状态机: {@code PENDING -> PROCESSING -> (SUCCESS|PARTIAL|FAILED)}.
 * 该实体只跟踪导入行的成功、覆盖与失败计数; 账号过期时间由账号快照和通用任务系统独立维护.
 * <p>
 * 任务状态更新走自定义 mapper SQL ({@code updateStage1Result}), 不走 MyBatis-Plus 的 {@code updateById}, 所以无乐观锁需求.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("account_import_task")
public class AccountImportTask extends CreateOnlyBaseEntity {

    @TableField("status")
    private ImportTaskStatus status;

    @TableField("total_rows")
    private Integer totalRows;

    @TableField("success_count")
    private Integer successCount;

    @TableField("overwrite_count")
    private Integer overwriteCount;

    @TableField("fail_count")
    private Integer failCount;

    @TableField("file_name")
    private String fileName;

    @TableField("operator")
    private String operator;

    @TableField("finished_at")
    private Instant finishedAt;
}
