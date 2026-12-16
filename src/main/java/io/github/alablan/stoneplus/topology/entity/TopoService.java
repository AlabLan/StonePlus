package io.github.alablan.stoneplus.topology.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务拓扑 - 逻辑服务 (服务类别维度, 如 "order-service").
 * <p>
 * 与 {@code process_managed.name} 的逐实例名是两层概念: 逻辑服务是跨主机
 * 的发布主体, 实例名是单机纳管时的称呼 (两者通常一致, 但拓扑不强约束).
 * uk_service_name 全局唯一.
 * <p>
 * 删除拦截: 服务下仍有实例绑定 (topo_instance) 时拒绝删除.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("topo_service")
public class TopoService extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("name")
    private String name;

    @TableField("category")
    private TopoServiceCategory category;

    /** 业务域归属 (逻辑外键 -> topo_domain.id); 可空 = 未归属; 服务集可跨域运行 (本列只用于归类, 不约束实例成员关系). */
    @TableField("domain_id")
    private String domainId;

    @TableField("description")
    private String description;
}
