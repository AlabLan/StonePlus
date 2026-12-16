package io.github.alablan.stoneplus.systemd.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * systemd 服务-标签关联 (1 个服务可绑 N 个标签, 1:n).
 * <p>
 * 标签定义共用 {@code process_label} (服务标签体系), 关系表独立 —
 * {@code process_label_relation} 的 process_id 列语义专属特征匹配纳管.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("systemd_label_relation")
public class SystemdLabelRelation extends CreateOnlyBaseEntity {

    /** 逻辑外键 -> systemd_service.id */
    @TableField("service_id")
    private String serviceId;

    /** 逻辑外键 -> process_label.id (共用服务标签定义) */
    @TableField("label_id")
    private String labelId;
}
