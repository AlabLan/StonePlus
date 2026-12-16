package io.github.alablan.stoneplus.topology.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.topology.dto.TopoBatchClusterRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindSubmitVO;
import io.github.alablan.stoneplus.topology.dto.TopoClusterCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterVO;
import io.github.alablan.stoneplus.topology.dto.TopoDomainVO;
import io.github.alablan.stoneplus.topology.dto.TopoDomainUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainAssignRequest;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceVO;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipBatchVO;
import io.github.alablan.stoneplus.topology.dto.TopoOverviewVO;
import io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceVO;
import io.github.alablan.stoneplus.topology.dto.TopoUnbindRequest;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;

import java.util.List;

/**
 * 服务拓扑门面 Service — 集群 / 逻辑服务 / 实例归属 / 成员关系 / 总览的操作全集.
 * <p>
 * 单门面而非按实体拆分: bind/unbind/改绑天然跨多表, 事务边界放一处最简单;
 * 读方法直接返回 VO (memberCount / instanceCount / serviceName / clusterNames
 * 等展示字段由 Service 层批量补齐防 N+1), Controller 不做装配.
 * <p>
 * 删除语义 (拦截矩阵, 详见 SPEC_SERVICE_TOPOLOGY):
 * <ul>
 *   <li>删集群: 有成员 → 拦截 30_155; 删服务: 有实例绑定 → 拦截 30_156 (无 force 参数, 对齐仓库先例)</li>
 *   <li>解绑实例 / 移除成员: 直接删, 同事务级联清理子行</li>
 *   <li>进程域级联: 单删纳管已绑 → 拦截 (由 ProcessManagedServiceImpl 抛 30_089);
 *       主机/账号删除 → {@link #deleteByProcessIds} 静默清理</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface ITopologyService {

    // ============ 业务域 ============

    TopoDomainVO createDomain(TopoDomainCreateRequest req);

    TopoDomainVO updateDomain(String id, TopoDomainUpdateRequest req);

    /** 删除业务域; 域下仍有集群/服务集时抛 TOPOLOGY_DOMAIN_NOT_EMPTY. */
    void deleteDomain(String id);

    /** 全量真实域列表 (供选择器/manager; "未归属"是虚拟桶, 不在此列). */
    List<TopoDomainVO> listDomains();

    /** 批量改集群归属 (domainId null = 清空为未归属). */
    void assignClusters(TopoDomainAssignRequest req);

    /** 批量改服务集归属 (domainId null = 清空为未归属). */
    void assignServices(TopoDomainAssignRequest req);

    // ============ 集群 ============

    TopoClusterVO createCluster(TopoClusterCreateRequest req);

    TopoClusterVO updateCluster(String id, TopoClusterUpdateRequest req);

    /** 删除集群; 仍有成员关系时抛 TOPOLOGY_CLUSTER_NOT_EMPTY. */
    void deleteCluster(String id);

    PageResult<TopoClusterVO> pageClusters(PageQuery query, String keyword);

    // ============ 逻辑服务 ============

    TopoServiceVO createService(TopoServiceCreateRequest req);

    TopoServiceVO updateService(String id, TopoServiceUpdateRequest req);

    /** 删除逻辑服务; 仍有实例绑定时抛 TOPOLOGY_SERVICE_NOT_EMPTY. */
    void deleteService(String id);

    PageResult<TopoServiceVO> pageServices(PageQuery query, String keyword, TopoServiceCategory category);

    // ============ 实例归属绑定 ============

    /**
     * 归组候选列表: 全部纳管 (含未绑) 联表投影; bound=null 全部 / true 仅已绑 / false 仅未绑.
     * 已绑行照常返回 (前端锁定勾选, 绑定即巡检).
     */
    PageResult<TopoInstanceVO> pageCandidates(PageQuery query, String keyword, Boolean bound);

    /**
     * 拓扑实例分页 (支持 serviceId / clusterId / status / bound / unclustered 过滤;
     * processIds 非空 = 按纳管 id 集反查, 供通用服务清单「所属服务集」列一页一次回填,
     * 未绑定的纳管 id 不返回行 — 前端按缺失回退「未加入」).
     * <p>
     * bound 三态: true=仅已绑 (清单反查等存量语义, 调用方显式传),
     * false=仅未绑, null=全部 (批量加入页默认: 不可加入行照常展示, 前端锁定勾选).
     * unclustered=true = 仅「已绑且无任何集群成员」的行 (批量加入集群的「仅看未指定集群」).
     * uptimeOrder: null=按服务名; "asc"/"desc"=按「已运行」时长排序 (口径同清单 orderBy=uptime),
     * 其余值一律忽略回退默认 — 调用方无需预校验.
     * labelIds 非空 = 服务标签筛选 (挂 processId, 未绑行照常参与, 批量加入页主筛选);
     * labelMatch null/空白=ALL, 其余非法值 400 (String fail-closed 手动解析, 枚举直收遇未知值 500 的坑).
     */
    PageResult<TopoInstanceVO> pageInstances(PageQuery query, String keyword, String serviceId,
            String clusterId, TopoInstanceStatus status, List<String> processIds,
            Boolean bound, Boolean unclustered, String uptimeOrder,
            List<String> labelIds, String labelMatch);

    /** 更新实例绑定: serviceId 值不同 = 改绑 (成员关系不动); status / remark 可选更新. */
    void updateInstance(String id, TopoInstanceUpdateRequest req);

    /** 批量绑定: 行级校验 (不存在/已归属 → skipped), 全部被跳过 → VALIDATION_ERROR. */
    TopoBindSubmitVO bind(TopoBindRequest req);

    /** 批量解绑 (删绑定 + 级联清成员关系); 全部不存在 → VALIDATION_ERROR. */
    void unbind(TopoUnbindRequest req);

    /** 补挂集群 (共享中间件), 幂等: 已存在的 (instance, cluster) 对静默跳过. */
    void addMemberships(String instanceId, List<String> clusterIds);

    /**
     * 批量加入集群 (批量加入页 clu 模式提交): 多实例 × 多集群, 增量语义 —
     * 只追加缺失的成员关系, 已存在的 (instance, cluster) 对按行跳过.
     * 行级 skipped (实例不存在 / 目标集群均已存在), 全部被跳过 → VALIDATION_ERROR 快速失败.
     */
    TopoMembershipBatchVO batchAddMemberships(TopoBatchClusterRequest req);

    /** 移除单个集群成员; 配对不存在 → TOPOLOGY_MEMBER_NOT_FOUND. */
    void removeMembership(String instanceId, String clusterId);

    // ============ 总览 ============

    /**
     * 矩阵 + 覆盖率纯读聚合; clusters/services 返回当前域切片的全量 (含零实例, 空洞即缺口).
     *
     * @param domainId null/空白 = 全部域 (存量行为); 具体域 id = 仅该域行/列双向切片;
     *                 "unassigned" = 未归属 (domain_id IS NULL) 切片. 非法 id 一律回退全部域.
     */
    TopoOverviewVO overview(String domainId);

    // ============ 进程域级联入口 (ProcessManagedServiceImpl 调用) ============

    /**
     * 按纳管 id 静默清理拓扑绑定 (实例 + 成员关系) — 主机/账号删除级联专用,
     * 不做任何拦截 (不能挡主机生命周期). 空/blank 入参安全返回.
     */
    void deleteByProcessIds(List<String> processIds);

    /**
     * 单删纳管前的绑定摘要 (拦截提示用): null=未纳拓扑;
     * 形如 {@code 服务「order-service」 (集群 A、B)}.
     */
    String describeBindingByProcessId(String processId);
}
