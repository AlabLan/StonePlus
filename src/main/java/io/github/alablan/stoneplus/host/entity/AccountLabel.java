package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * SSH账号标签.
 * <p>
 * 镜像 {@link HostLabel} 的独立标签体系 (2026-08-20 决策): 标签贴在账号上,
 * 不与主机标签混用. SSH Operation 按"标签选账号"链路工作
 * ({@code account_label_relation.account_id -> host_account.id}).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("account_label")
public class AccountLabel extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("label_name")
    private String labelName;

    @TableField("label_desc")
    private String labelDesc;

    @TableField("color")
    private String color;
}
