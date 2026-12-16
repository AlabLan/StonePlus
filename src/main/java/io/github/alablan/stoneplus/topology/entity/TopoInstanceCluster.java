package io.github.alablan.stoneplus.topology.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务拓扑 - 实例在集群中的成员关系 (N:M, 镜像 process_label_relation 模式).
 * <p>
 * 共享中间件 (nginx/mysql 等) 的同一实例可挂多个集群; uk(instance_id, cluster_id)
 * DB 层兜底, Java 侧去重是双保险 (对齐 V9 关联表决策). 只增删不改 → CreateOnlyBaseEntity.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("topo_instance_cluster")
public class TopoInstanceCluster extends CreateOnlyBaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("instance_id")
    private String instanceId;

    @TableField("cluster_id")
    private String clusterId;
}
