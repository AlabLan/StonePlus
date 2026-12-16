package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 主机标签.
 * <p>
 * 标签贴在机器上 (host 级), 不贴在账号上. SSH Operation 按"标签选主机 → 选账号"链路工作.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host_label")
public class HostLabel extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("label_name")
    private String labelName;

    @TableField("label_desc")
    private String labelDesc;

    @TableField("color")
    private String color;
}