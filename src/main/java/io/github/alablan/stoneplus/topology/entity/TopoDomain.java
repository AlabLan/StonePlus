package io.github.alablan.stoneplus.topology.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务拓扑 - 业务域 (服务集与集群之上的组织维度, SPEC_SERVICE_DOMAIN).
 * <p>
 * 纯组织维度: 所有人可见所有域, 无权限/数据隔离. 集群单域归属 (不可跨域),
 * 服务集单域归属但其实例可跨域部署 (成员关系 N:M 天然支持, 本实体不参与校验).
 * 删除拦截: 域下仍有集群或服务集时拒绝删除 (TopologyServiceImpl.deleteDomain).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("topo_domain")
public class TopoDomain extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("name")
    private String name;

    @TableField("description")
    private String description;
}
