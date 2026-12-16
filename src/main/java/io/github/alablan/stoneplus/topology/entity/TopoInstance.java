package io.github.alablan.stoneplus.topology.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 服务拓扑 - 实例归属绑定 (部署路径 → 逻辑服务).
 * <p>
 * 拓扑不发明实例: 一行 = 一个 {@code process_managed} 纳管 (V31 不可变三元组
 * host + account + deploy_path) 归属到某个逻辑服务. {@code uk_process_id}
 * 全局唯一 = "一个部署路径下只会有一个服务" 由 DB 强制, 应用层查重只是前置友好提示.
 * <p>
 * 进程域级联 (无 FK, 事务内手工保证):
 * <ul>
 *   <li>单删纳管: 已纳拓扑时拦截 (PROCESS_TOPOLOGY_BOUND), 先解绑</li>
 *   <li>主机/账号删除级联: 静默清理绑定 (ITopologyService.deleteByProcessIds)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("topo_instance")
public class TopoInstance extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableField("service_id")
    private String serviceId;

    @TableField("process_id")
    private String processId;

    @TableField("status")
    private TopoInstanceStatus status;

    @TableField("remark")
    private String remark;
}
