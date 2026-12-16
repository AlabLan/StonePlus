# 服务拓扑 — `topology/`

> **代码位置**：`io.github.alablan.stoneplus.topology`（controller / service / entity / mapper / option）
> **职责**：对纳管实例的逻辑组织 —— 集群 (N) × 逻辑服务 (X) 矩阵 + 实例归属绑定，为发版/回滚提供发布目标（发布单元 = 服务 × 集群）。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。设计决策与完整拦截矩阵看 `docs/SPEC_SERVICE_TOPOLOGY.md`。

---

## `topology/` — 服务拓扑 (SPEC_SERVICE_TOPOLOGY, V32, 2026-11-07)

> **核心不变量**: `topo_instance.uk_process_id` 全局唯一 = **一个部署路径只归属一个逻辑服务**（DB 强制，应用层查重只是前置提示）；共享中间件 = 同一实例挂多条 `topo_instance_cluster` 成员关系。拓扑不发明实例：实例锚点复用 V31 的 `(host, account, deploy_path)` 不可变三元组，读路径实时 JOIN 无快照列。
> **业务域不变量 (V35, SPEC_SERVICE_DOMAIN)**: 域 = 服务集/集群之上的纯组织维度（无权限隔离）。**集群单域归属（不可跨域）**；**服务集单域归属但可跨域运行**（domain_id 只归类，实例成员关系 N:M 天然跨任意域）。**域不是命名空间**：`uk_service_name`/`uk_cluster_name` 仍全局唯一，防"不同域重复建设同名服务集"。V35 零回填，存量 domain_id=NULL=未归属；无可靠事实信号不自动归类。
> **删除语义两级**（拦截矩阵见 SPEC §4）：删集群/删服务 = **拦截**（30_155/30_156，先移出/解绑）；进程单删 = **拦截**（30_089，ProcessManagedServiceImpl 抛，摘要来自 `describeBindingByProcessId`）；主机/账号删除级联 = **静默清理**（`ITopologyService.deleteByProcessIds`）。仓库无 force 参数，别加。

| 文件 | 作用 |
|---|---|
| `topology/controller/TopoDomainController.java` | `/topo/domains`: list/create/update/delete + **批量改归属**（`PUT /clusters/assign`、`/services/assign`，`{ids[], domainId}`，domainId 省略=清空为未归属）；域下有集群/服务集时删域拦截 30_162 |
| `topology/entity/TopoDomain.java` + `mapper/TopoDomainMapper.java` | 业务域实体（BaseEntity 全套）+ 纯 BaseMapper；`uk_domain_name` 全局唯一 |
| `topology/dto/TopoDomain*.java` | DomainVO（带 clusterCount/serviceCount）/ Create·UpdateRequest / **AssignRequest**（cluster/service 共用，domainId 可空）；cluster/service 的 request 加 domainId、VO 加 domainId+domainName |
| `topology/option/TopoDomainOptionProvider.java` | options 通道 type=`topo-domain`（attrs 空）；cluster/service provider 的 subLabel 带域名便于归类甄别；**目录数 8→9** |
| `topology/controller/TopoClusterController.java` | `/topo/clusters`: page/create/update/delete；类级 `topology:view` 写方法 `topology:operate`（CASBIN 收口换芯）；VO 带 memberCount + **serviceCount（distinct 服务集, 2026-11-08 目录列）** + domainId/domainName |
| `topology/controller/TopoServiceController.java` | `/topo/services`: 同型 + category 筛选；VO 带 instanceCount + **clusterCount（distinct 集群）/ unclusteredCount（未指定集群实例数, 2026-11-08 目录列）** |
| `topology/controller/TopoInstanceController.java` | `/topo/instances`: **candidates（`bound` 三态，已绑行照常返回=绑定即巡检）** / page（**bound 三态透传：不传=全部（批量加入页「全部」视图）/ true=仅已绑（清单反查必须显式传）/ false=仅未绑；`unclustered=true`=已绑且无任何集群（批量加入集群「仅看未指定集群」）；**`uptimeOrder=asc|desc` 按「已运行」排序（2026-11-10 发布单元页表头，口径与 ProcessManagedServiceImpl orderBy=uptime 完全一致：asc=刚启动在前=startTime DESC、ISNULL 键让非运行行垫底；Service 层白名单归一，其余值忽略回退服务名序；SQL 走 `<choose>` 常量分支零注入）；`labelIds` 服务标签筛选 + `labelMatch=ALL|ANY`（2026-11-11 批量页：labelIds 挂 processId 未绑行照常参与；keyword 覆盖 进程名/IP/账号/部署路径；labelMatch String fail-closed 手动解析，非法值 400 — 枚举直收遇未知值 500 的坑，AccountExportScope 先例）**；VO 尾段透传进程字段：processStartTime/listeningPorts（已运行/监听端口列）+ labelIds（标签列）+ mainPid/execStart/execStop（通用启停确认层 ProcessActionTarget 四元，2026-11-09）+ debugRunning/lastMatchCount（DEBUG/候选 N 角标）+ lastHealthCheckAt（最近探活列）——列口径与 ProcessManagedVO 同名一致**）/ bind（行级 skipped，全跳过→10_001，上限常量 200）/ unbind / update（serviceId 值不同=改绑，成员关系不动）/ 补挂集群（幂等）/ **`POST /batch-clusters`（多纳管 id × 多集群增量加入，行级 skipped：实例不存在或未加入服务集 / 目标集群均已存在；全跳过→10_001；入参用 processId 而非 instance id — 前端两模式统一以纳管 id 为勾选键，服务层经 uk_process_id 解析）** / 移除成员 |
| `topology/controller/TopoOverviewController.java` | `GET /topo/overview?domainId=`: 矩阵 + 覆盖率 + cells（服务×集群×业务态分布）+ **domains 选择器列表 + outOfDomainCount（2026-11-28 起双向跨域计数）**；domainId 省略=全部域（存量行为），具体 id=`"unassigned"`=**行/列双向切片**，非法 id fail-open 回退全部；clusters/services 返回当前切片的全量含零实例（空洞即缺口，前端不补维度） |
| `topology/service/ITopologyService.java` + `impl/TopologyServiceImpl.java` | **单门面**（bind 跨多表，事务边界一处；避免 ITopoServiceService 命名尴尬）；无 MP ServiceImpl 基类（域跨 4 表直接编排 Mapper，含跨域的 ProcessManagedMapper / ProcessLabelRelationMapper）；读方法返回 VO（serviceName/clusterNames/labelIds/memberCount 批量补齐防 N+1；**labelIds 挂在 processId 上与绑定无关，未绑行照常携带**，复用 ProcessLabelRelationMapper.selectByProcessIds 一次 IN + 内存分组）；批量 insert 关联行**必须显式 setCreateTime**（自定义 batchInsert 不走 AuditFillHandler，ProcessLabelRelation 先例） |
| `topology/entity/` | TopoCluster / TopoService / TopoInstance (BaseEntity) + TopoInstanceCluster (CreateOnlyBaseEntity)；枚举 TopoServiceCategory / TopoClusterEnv(可空) / TopoInstanceStatus 全部 `@EnumValue @JsonValue code=name()` 存 varchar |
| `topology/mapper/TopoInstanceMapper.java` | **联表读只服务只读场景**（candidates + instances/page 共用 `selectRowPage`，投影 record；列序必须与 record 组件序一致 — MyBatis record 构造器按位映射，见 ProcessManagedMapper.KeyCount 先例）；**keyword 覆盖 进程名/IP/账号/部署路径**（2026-11-11 补 a.username — host_account 已在 JOIN 里）；**labelIds 筛选 = EXISTS 打 process_label_relation**（ALL=逐标签 EXISTS AND / ANY=单 EXISTS + label_id IN，labelMatch 由 Service 层归一只传 "ALL"/"ANY"，全 `#{}` 零注入）；overview 聚合（unbound 反连接 / 服务×态 / 服务×集群×态 / **服务×未指定集群 NOT EXISTS** — ServiceRow.unclusteredCount 供覆盖视图列）；**instances/page 支持 `processIds` 批量反查**（csv/重复参数 → List, cap 200=VALIDATION_ERROR, 供通用服务清单列回填; 未绑定 id 不返回行）；投影含 `process_start_time`/`listening_ports`（注意列名是 `listening_ports` 不是 listening_ports_json — 实体字段名 ≠ 列名，MySQL json 类型直接 SELECT 即得字符串） |
| `topology/mapper/TopoInstanceClusterMapper.java` | 成员关系 CRUD + countGroupByCluster（批量 memberCount）+ **countDistinctServiceGroupByCluster（serviceCount）** + deleteByInstanceIds（级联入口） |
| `topology/option/TopoClusterOptionProvider.java` + `TopoServiceOptionProvider.java` | options 通道 type=`topo-cluster`(attrs: env) / `topo-service`(attrs: category, subLabel=description)；Registry 启动期校验自动收编 |
| `V32__service_topology.sql` | 4 张表；process_id 用 varchar(32) 对齐 process_managed.id 列宽（V31 先例） |

### 坑

- **stateCounts 键用 String 不用枚举**：`TopoOverviewVO` 内嵌 record 的 stateCounts 是 `Map<String, Long>`（键=业务态 code），与 workbench 的 `Map<String, Long>` 口径一致，避开枚举做 Map key 的序列化不确定性。
- **改绑 = `PUT /topo/instances/{id}` serviceId 值不同才校验**（V31 “值不同才拒” 判等哲学；整表单回传同值放行）。
- **remark 清空传空串**（全局 update-strategy NOT_NULL，null=不带即不动）。
- **options 目录数**：`OptionApiIT.catalog_contains_all_nine_types` 守 9 类型（V35 加 topo-domain）—— 新增 provider 要同步改这个断言。
- **批量改归属清空用 `set(null)`**：MP 默认 NOT_NULL 会静默跳过 `set(null)`，清空归属（改成未归属）必须走 `LambdaUpdateWrapper.set(field, null)`；`assignClusters/assignServices` 已用此法，别改回实体 set。
- **域删除拦截 30_162**：域下仍有集群或服务集时拒绝（count>0），无 force 参数，同集群/服务集两级拦截哲学。
- **overview 域切片**：非法 domainId fail-open 回退全部域（不让坏 query 打空台账）；单域视图的 cells 只留 `serviceId∈该域 AND clusterId∈该域`，**恰一侧在切片内**的跨域格子（本域服务集×域外集群 + 域外服务集×本域集群，2026-11-28 起双向计数）计入 outOfDomainCount 不进矩阵，双侧都在域外的格子不计不显；serviceRows 的 total 仍含跨域实例（口径不丢数据）。详情页（缺口限同域 + 跨域实卡/实组保留）必须调**全局** overview 客户端切片——带 domainId 调后端会把跨域 cells 丢掉，见 [`../frontend/views-topo.md`](../frontend/views-topo.md)。
- **前端手写类型**：`api/options.ts` 的 attrs narrowings 可选扩展 topo 类型（gen:api 不会覆盖通道契约）。
- **监听端口 JSON 兜底**：`listening_ports` 旧格式 `[22,80]` 反序列化失败 → 兜底 null（VO 也 null，前端显示「未知」，口径同 ProcessManagedController.PORT_BINDING_LIST_TYPE）。
- **两动作拆分**（2026-11-08）：加入服务集（bind）与加入集群（batch-clusters / memberships）是两个动作两条链路，bind 的 `clusterIds` 参数保留但批量页不再使用（传空数组）。

---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 设计决策与发版铺垫（P2）：`docs/SPEC_SERVICE_TOPOLOGY.md`
- 业务域设计：`docs/SPEC_SERVICE_DOMAIN.md`
- 发版/回滚落地设计（P0 定稿，未实施）：`docs/SPEC_RELEASE_ROLLBACK.md`
- 实例锚点（不可变三元组）：[`../crosscutting/decisions-domain.md`](../crosscutting/decisions-domain.md)（V31 行）
- 引用数据通道：[`option.md`](option.md)
