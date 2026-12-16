package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务标签.
 * <p>
 * 标签贴在服务纳管 (process_managed) 上, 与主机标签 / 账号标签完全独立.
 * 独立表镜像 {@code host_label} 模式, 互不影响 (对齐 V6 账号标签决策).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_label")
public class ProcessLabel extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("label_name")
    private String labelName;

    @TableField("label_desc")
    private String labelDesc;

    @TableField("color")
    private String color;
}
