package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 导入任务每行结果.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("account_import_row")
public class AccountImportRow extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> account_import_task.id */
    @TableField("task_id")
    private String taskId;

    @TableField("row_num")
    private Integer rowNum;

    @TableField("ip")
    private String ip;

    @TableField("username")
    private String username;

    @TableField("account_type")
    private AccountType accountType;

    @TableField("overwrite")
    private Boolean overwrite;

    @TableField("status")
    private ImportRowStatus status;

    @TableField("error_message")
    private String errorMessage;

    @TableField("host_created")
    private Boolean hostCreated;

    @TableField("account_id")
    private String accountId;
}
