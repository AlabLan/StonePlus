package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * SSH账号-标签关联.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("account_label_relation")
public class AccountLabelRelation extends CreateOnlyBaseEntity {

    @TableField("account_id")
    private String accountId;

    @TableField("label_id")
    private String labelId;
}
