package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 主机-标签关联.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host_label_relation")
public class HostLabelRelation extends CreateOnlyBaseEntity {

    @TableField("host_id")
    private String hostId;

    @TableField("label_id")
    private String labelId;
}
