import { del, get, post, put } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

/**
 * R: 剥掉 schema 的可选性 — 仅用于「后端保证必有」的字段。
 * 后端全局 non_null 序列化 (application.yml default-property-inclusion):
 * 值为 null 的键整个从 JSON 缺席, 因此真正可空的字段走 Absentable 保持可选 —
 * 消费方必须兜底 (?? [] / v-if / Array.isArray), 直接取值在 TS 层报错而不是运行时 undefined。
 */
type R<T> = { [K in keyof T]-?: T[K] }
type Absentable<T, K extends keyof T> = Omit<R<T>, K> & { [P in K]?: T[P] }

/** 未绑行 id/serviceId/serviceName 为 null (TopoInstanceVO javadoc); 运行时采集项 (pid/端口/探活/标签) 未采集时同样缺席 */
export type TopoInstanceVO = Absentable<
  components['schemas']['TopoInstanceVO'],
  | 'id' | 'serviceId' | 'serviceName' | 'remark'
  | 'clusterIds' | 'clusterNames' | 'labelIds' | 'listeningPorts'
  | 'processStartTime' | 'mainPid' | 'execStart' | 'execStop' | 'debugRunning'
  | 'lastMatchCount' | 'lastHealthCheckAt'
>
export type TopoClusterVO = Absentable<components['schemas']['TopoClusterVO'], 'env' | 'description' | 'domainId' | 'domainName'>
export type TopoServiceVO = Absentable<components['schemas']['TopoServiceVO'], 'description' | 'domainId' | 'domainName'>
/** 业务域 (SPEC_SERVICE_DOMAIN); 未归属是虚拟桶, 不作为 DomainVO 存在 */
export type TopoDomainVO = R<components['schemas']['TopoDomainVO']>
export type TopoBindSubmitVO = R<components['schemas']['TopoBindSubmitVO']>
export type TopoBindSkipVO = R<components['schemas']['TopoBindSkipVO']>
export type TopoMembershipBatchVO = R<components['schemas']['TopoMembershipBatchVO']>
export type TopoMembershipSkipVO = R<components['schemas']['TopoMembershipSkipVO']>

export type TopoClusterEnv = NonNullable<TopoClusterVO['env']>
export type TopoServiceCategory = NonNullable<TopoServiceVO['category']>
export type TopoInstanceStatus = NonNullable<TopoInstanceVO['status']>

/** 总览聚合 — 嵌套的 ServiceRow / ClusterCol / Cell 同样剥掉可选性 (R 只剥顶层, 手动递归一层);
 *  stateCounts 对零实例格可缺席, env 可空 */
export type TopoServiceRow = Absentable<components['schemas']['ServiceRow'], 'stateCounts' | 'domainId' | 'domainName'>
export type TopoClusterCol = Absentable<components['schemas']['ClusterCol'], 'env' | 'domainId' | 'domainName'>
export type TopoOverviewCell = Absentable<components['schemas']['Cell'], 'stateCounts'>
export type TopoOverviewVO = Omit<R<components['schemas']['TopoOverviewVO']>, 'services' | 'clusters' | 'cells' | 'domains'> & {
  services: TopoServiceRow[]
  clusters: TopoClusterCol[]
  cells: TopoOverviewCell[]
  domains: components['schemas']['DomainCol'][]
}

export type TopoClusterCreateRequest = components['schemas']['TopoClusterCreateRequest']
export type TopoClusterUpdateRequest = components['schemas']['TopoClusterUpdateRequest']
export type TopoServiceCreateRequest = components['schemas']['TopoServiceCreateRequest']
export type TopoServiceUpdateRequest = components['schemas']['TopoServiceUpdateRequest']
export type TopoBindRequest = components['schemas']['TopoBindRequest']
export type TopoUnbindRequest = components['schemas']['TopoUnbindRequest']
export type TopoInstanceUpdateRequest = components['schemas']['TopoInstanceUpdateRequest']
export type TopoMembershipAddRequest = components['schemas']['TopoMembershipAddRequest']
export type TopoBatchClusterRequest = components['schemas']['TopoBatchClusterRequest']
export type TopoDomainCreateRequest = components['schemas']['TopoDomainCreateRequest']
export type TopoDomainUpdateRequest = components['schemas']['TopoDomainUpdateRequest']
export type TopoDomainAssignRequest = components['schemas']['TopoDomainAssignRequest']

/** overview 域切片: undefined = 全部域; 具体域 id = 双向切片; "unassigned" = 未归属虚拟桶 */
export const TOPO_UNASSIGNED = 'unassigned'

/**
 * 同域判定（详情页缺口限定的口径，2026-11-28）: 域 id 相等，双方均未归属（都缺 domainId）也算同桶。
 * 详情页统一口径：缺口只在本域×本域网格里定义；跨域真实部署保留展示，仅打域标注。
 */
export const sameTopoDomain = (a?: string, b?: string) => (a ?? null) === (b ?? null)

export interface TopoClusterPageParams {
  keyword?: string
}

export interface TopoServicePageParams {
  keyword?: string
  category?: string
}

export interface TopoInstancePageParams {
  keyword?: string
  serviceId?: string
  clusterId?: string
  status?: string
  /**
   * bound 三态: true=仅已绑 / false=仅未绑 / 不传=全部 (批量加入页「全部」视图).
   * 通用服务清单「所属服务集」列反查必须显式传 true, 否则未绑行会混入回填.
   */
  bound?: boolean
  /** 仅「已绑且无任何集群成员」的行 (批量加入集群的「仅看未指定集群」) */
  unclustered?: boolean
  /** 按纳管 id 集反查 (通用服务清单「所属服务集」列回填); csv 序列化, Spring 自动拆分成 List */
  processIds?: string[]
  /**
   * 按「已运行」时长排序 (2026-11-10, 发布单元页已运行表头): "asc"=刚启动在前 / "desc"=最久在前,
   * 口径同通用服务清单 orderBy=uptime; 不传 = 按服务名 (存量默认). 后端白名单校验, 其余值忽略.
   */
  uptimeOrder?: 'asc' | 'desc'
  /**
   * 服务标签筛选 (2026-11-10, 批量加入/移出页): 挂 processId 与绑定无关 — 未绑行照常参与,
   * 批量加入页按标签圈定人群的主筛选; csv 序列化, Spring 自动拆分成 List.
   */
  labelIds?: string[]
  /** 标签匹配模式: ALL=同时含全部所选 (缺省) / ANY=含任一; 仅 labelIds ≥ 2 时有意义 */
  labelMatch?: 'ALL' | 'ANY'
}

export const getTopoOverview = (domainId?: string) =>
  get<TopoOverviewVO>(API.TOPO_OVERVIEW, domainId ? { domainId } : undefined)

// ============ 业务域 ============

export const listTopoDomains = () => get<TopoDomainVO[]>(API.TOPO_DOMAIN_LIST)
export const createTopoDomain = (req: TopoDomainCreateRequest) =>
  post<TopoDomainVO>(API.TOPO_DOMAIN_CREATE, req)
export const updateTopoDomain = (id: string, req: TopoDomainUpdateRequest) =>
  put<TopoDomainVO>(API.TOPO_DOMAIN_UPDATE(id), req)
export const deleteTopoDomain = (id: string) => del<void>(API.TOPO_DOMAIN_DELETE(id))
/** 批量改归属: domainId null = 清空为未归属; 集群/服务集 id 列表分别走不同端点 */
export const assignTopoClusters = (req: TopoDomainAssignRequest) =>
  put<void>(API.TOPO_DOMAIN_ASSIGN_CLUSTERS, req)
export const assignTopoServices = (req: TopoDomainAssignRequest) =>
  put<void>(API.TOPO_DOMAIN_ASSIGN_SERVICES, req)

// ============ 集群 ============

export const pageTopoClusters = (query: PageQuery, params: TopoClusterPageParams = {}) =>
  get<PageResult<TopoClusterVO>>(API.TOPO_CLUSTER_PAGE, { ...query, ...params })

export const createTopoCluster = (req: TopoClusterCreateRequest) =>
  post<TopoClusterVO>(API.TOPO_CLUSTER_CREATE, req)

export const updateTopoCluster = (id: string, req: TopoClusterUpdateRequest) =>
  put<TopoClusterVO>(API.TOPO_CLUSTER_UPDATE(id), req)

export const deleteTopoCluster = (id: string) => del<void>(API.TOPO_CLUSTER_DELETE(id))

// ============ 服务集 ============

export const pageTopoServices = (query: PageQuery, params: TopoServicePageParams = {}) =>
  get<PageResult<TopoServiceVO>>(API.TOPO_SERVICE_PAGE, { ...query, ...params })

export const createTopoService = (req: TopoServiceCreateRequest) =>
  post<TopoServiceVO>(API.TOPO_SERVICE_CREATE, req)

export const updateTopoService = (id: string, req: TopoServiceUpdateRequest) =>
  put<TopoServiceVO>(API.TOPO_SERVICE_UPDATE(id), req)

export const deleteTopoService = (id: string) => del<void>(API.TOPO_SERVICE_DELETE(id))

// ============ 实例归属 ============

/** 未加入服务集的实例 (bound=false 走 candidates 反连接) */
export const pageUnboundCandidates = (query: PageQuery, keyword?: string) =>
  get<PageResult<TopoInstanceVO>>(API.TOPO_INSTANCES_CANDIDATES, { ...query, keyword, bound: false })

/** 与后端 TopologyServiceImpl.MAX_BATCH_ITEMS 对齐: processIds 批量反查/绑定类提交单次上限 (超限后端 400) */
export const TOPO_INSTANCE_BATCH_MAX = 200

/**
 * 拓扑实例分页 (bound 三态见 TopoInstancePageParams; 缺省由调用方决定语义)。
 * processIds 反查时以逗号拼接 — Spring MVC 把 csv 自动绑定成 List<String>,
 * 规避 axios 数组默认 `x[]=` 键名 Spring 不识别的坑 (对齐 options.ts 通道的处理哲学)。
 * 数量不得超过 TOPO_INSTANCE_BATCH_MAX (通用服务清单按页 ≤100 条反查, 留有一倍余量)。
 */
export const pageTopoInstances = (query: PageQuery, params: TopoInstancePageParams = {}) => {
  const { processIds, labelIds, ...rest } = params
  const csv = processIds && processIds.length > 0 ? processIds.join(',') : undefined
  const labelCsv = labelIds && labelIds.length > 0 ? labelIds.join(',') : undefined
  return get<PageResult<TopoInstanceVO>>(API.TOPO_INSTANCES_PAGE, {
    ...query, ...rest, processIds: csv, labelIds: labelCsv
  })
}

export const bindTopoInstances = (req: TopoBindRequest) =>
  post<TopoBindSubmitVO>(API.TOPO_INSTANCE_BIND, req)

export const unbindTopoInstances = (req: TopoUnbindRequest) =>
  post<void>(API.TOPO_INSTANCE_UNBIND, req)

export const updateTopoInstance = (id: string, req: TopoInstanceUpdateRequest) =>
  put<void>(API.TOPO_INSTANCE_UPDATE(id), req)

export const addTopoMemberships = (instanceId: string, req: TopoMembershipAddRequest) =>
  post<void>(API.TOPO_INSTANCE_MEMBERSHIP_ADD(instanceId), req)

/** 批量加入集群 (批量加入页 clu 模式提交; 多实例 × 多集群增量加入, 行级 skipped) */
export const batchAddTopoClusters = (req: TopoBatchClusterRequest) =>
  post<TopoMembershipBatchVO>(API.TOPO_INSTANCE_BATCH_CLUSTERS, req)

export const removeTopoMembership = (instanceId: string, clusterId: string) =>
  del<void>(API.TOPO_INSTANCE_MEMBERSHIP_REMOVE(instanceId, clusterId))
