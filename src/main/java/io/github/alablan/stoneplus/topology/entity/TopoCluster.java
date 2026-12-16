package io.github.alablan.stoneplus.topology.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务拓扑 - 集群.
 * <p>
 * 集群与服务是两个平行维度 (XY 矩阵), 实例通过 {@link TopoInstanceCluster}
 * 成员关系挂到集群, 一个实例可属于多个集群 (共享中间件).
 * 删除拦截: 集群下仍有成员关系时拒绝删除 (TopologyServiceImpl.deleteCluster).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("topo_cluster")
public class TopoCluster extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("name")
    private String name;

    @TableField("env")
    private TopoClusterEnv env;

    /** 业务域归属 (逻辑外键 -> topo_domain.id); 可空 = 未归属; 集群不可跨域. */
    @TableField("domain_id")
    private String domainId;

    @TableField("description")
    private String description;
}
