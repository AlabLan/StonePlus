package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 服务-标签关联 (1 个服务可绑 N 个标签, 1:n).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_label_relation")
public class ProcessLabelRelation extends CreateOnlyBaseEntity {

    @TableField("process_id")
    private String processId;

    @TableField("label_id")
    private String labelId;
}
