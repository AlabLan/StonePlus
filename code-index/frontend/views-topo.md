# 前端页面 — 服务台账（矩阵总览 / 详情页 / 集群与服务集目录）

> **代码位置**：`stonePlusWeb/src/views/topo/` + `components/business/Topo*.vue`
> **职责**：纳管实例归属台账：矩阵总览（纯读导航）+ 三级整页详情 + 目录 CRUD + 唯一加入流程（批量加入页）。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。
> 2026-11-08 IA 重构：菜单收敛为「服务台账」一项（目录页/详情页/批量页均不进菜单），矩阵点击全部升级为路由整页详情，实例操作收敛到详情页。**2026-11-10 起菜单 order 5 排服务管理 section 首位**（通用服务 10 / systemd 15 / 标签 20 不变）——服务全量录入后台账是日常主入口；navigation.test.ts 顺序断言已同步。

---

### 用户视角术语表（2026-11-08 定稿，全部用户可见文案的唯一口径）

| 内部概念 | 用户可见词 | 弃用词（禁止再出现在 UI/后端消息） |
|---|---|---|
| topo_domain | **业务域** | 租户（误导成权限隔离）、域（太泛，与 systemd/process 域撞） |
| domain_id = NULL | **未归属** | — |
| topo_service | **服务集** | 服务（易与「通用服务」= 纳管进程混淆）、逻辑服务 |
| topo_instance | 实例 / 服务实例 | 归组、拓扑实例 |
| bind | **加入服务集** | 归组绑定、绑定 |
| unbind | **移出服务集** | 解绑 |
| 改 serviceId | **调整服务集** | 改绑 |
| 部署集群缺失 | **未指定集群** | 未挂集群、挂 |
| membership 增删 | **调整所在集群 / 加入集群 / 移出集群** | 挂载、补挂、部署到集群 |
| 集群目录列 | **在用服务集**（k / N） | 覆盖服务、已部署服务集 |
| 服务集目录列 | **所在集群**（k / N） | 覆盖集群、已部署集群 |
| 矩阵格子实体页 | **发布单元**（服务集 × 集群） | 格子抽屉 |
| 行头/格子点击进入的页面 | **详情**（集群详情 / 服务集详情，对齐「主机详情」命名惯例） | **下探**（开发者黑话，2026-11-08 五次修订禁用）、弹出、抽屉 |

**「部署」一词保留给未来发版功能**——登记是记账不是部署动作；实例 ↔ 集群关系统一叫「所在集群」。
**加入服务集与加入集群是两个独立动作**（组合表单被用户否掉）：归属（恰一个服务集）与位置（0..N 集群）分开登记；总览缺口格的「填格子」意图用**两步接力**保住：缺口 → 加入服务集（预选）→ 结果弹窗「下一步：加入集群 X」→ 完成。

**入口收敛（2026-11-08 四次修订 + 2026-11-09 移出入口补充，本次 IA 重构的纲领）**：
- **加入类只有一个流程** = `/topo/bind-batch`；其它位置只做「带上下文预填的跳转」（详情页空态按钮 / 总览未加入卡 / 清单批量栏）。**页头 radio 加入/移出两 op 均可页内切 服务集/集群（2026-11-10 起加入模式不再锁死 svc）**：切换保持当前 op 路径、剥离维度专属预填（svc 侧 serviceId/nextClusterId/seg，clu 侧 clusterIds）并清勾选——两维度可选项不相交；接力弹窗（加入服务集 → 下一步：加入集群）保留不变。
- **移出类两个层面**：单实例/整组操作在详情页实例表（`TopoInstanceTable` 的更多菜单与勾选批量条）；**跨服务集/跨集群的批量移出走同页 op=remove**（总览「已加入服务集」卡入口，页内 radio 切移出服务集/移出集群）——加入与移出是同一页的镜像操作。
- **矩阵 = 纯读导航**：点击行头或格子永远是路由跳转，不在总览页做任何写操作（统计卡跳转除外）。
- **用户可见文案禁用「下探」**——开发者内部交流可用，UI 一律说「查看 / 详情 / 明细」。

文案原则：拓扑操作只动登记不动进程——移出类确认框必须带「通用服务本身不受影响：进程不会停止」**且逐实例列出将从哪移出什么**：共享构建器 `utils/topoRemoveTable.ts`（ElMessageBox 内容在 body 下走内联样式，加入/移出两场景一处维护）渲染规整三列小表「实例 / 所属服务集 / 集群记录(清空 N 个) 或 移出集群(「X」)」，≥7 个折叠前 6 + 折行——批量页与实例表批量条共用，2026-11-09 定稿；**2026-11-28 增 `removeKeywordConfirmMessage` 包装（= removeConfirmMessage + 追加一行「输入「移出」以确认」强调提示），配套实例表批量条移出的关键词确认弹窗 (deleteConfirm.ts keyword=「移出」)**；删除拦截类必须带计数与下一步指引（口径与后端 30_155/30_156 一致），不暴露错误码与「兜底」字样。**批量页页头文字三层各司其职、不重复**（2026-11-09 用户否掉"副标题+筛选提示+底栏提示讲同一件事"的堆字版）：副标题=一句话动作边界，筛选行提示=仅加入模式解释置灰行（移出模式无），底栏提示=一条差异信息，详细后果只放确认弹窗。

**服务集 ↔ 集群是多对多推导关系**：数据模型里服务集不绑集群，「gateway 在集群 A」= gateway 的成员实例中有人所在集群为 A。共享实例在服务集详情页的每个所属集群分组下各出现一次（台账语义，分组页有说明文案）。

### 页面与路由

| 文件 | 作用 |
|---|---|
| `views/topo/TopologyOverviewView.vue` | **矩阵总览（唯一菜单入口「服务台账」/topo）**：**业务域选择器**（el-select：全部域/各真实域/未归属，与 svc/clu 视角正交，存 query `?domain=`，切域重取 overview；旁"管理业务域"链接 → `/topo/config?tab=domain`；单域视图显示"域外部署 N"提示条）；slot-strip 行=服务集/集群（el-radio-button 转置），格子数字=实例数 + 最差业务态点；**类别/环境是独立吸附列**（`tagcol`，sticky left=200px 与名字列一起横向冻结——2026-11-09 三次返工定稿：不放名字旁不放第二行，用户只认独立表头列）；**行维度客户端分页**（el-pagination 10/20/50，筛选变化回第 1 页；列维度始终全量目录序）；筛选：关键字 / 类别（svc）/ **环境（clu，2026-11-09 补）** / 只看异常 / 只看缺口，切视角自动清对方专属筛选；**行头点击 → /topo/services/:id 或 /topo/clusters/:id，格子（实/虚）点击 → /topo/clusters/:cid/services/:sid**；未指定集群数字 → 服务集详情；统计卡：加入比例 / 已加入 / 未加入（operate → bind-batch `seg=unbound`）/ 服务集 / 集群（跳 config）；**可点元素 hover 反馈公约**：可点卡片/行头/格子/分组头一律 cursor:pointer + hover 背景/边框/位移过渡（.stat.clickable / .rowhead / .slot / .card / .grp-h）|
| `views/topo/TopologyClusterDrillView.vue` | **集群详情 `/topo/clusters/:clusterId`**（props: clusterId，路由 title「集群详情」）：概况栏（成员实例/在用服务集 k（域外 m）/缺口 g=虚卡数）+ 服务集卡片墙（实卡=有实例（任意域，域外实卡带域名 chip + tooltip 标注）/虚卡=**同域缺口**，hover tooltip 带状态分布，点击 → 发布单元页）；**2026-11-28 域口径收敛**：缺口卡限与集群同域（`api/topo.ts` `sameTopoDomain`，双方未归属同桶），域外零实例服务集不再出现；数据 = **全局** overview 客户端切片（不能带 domainId 调——后端切片会丢跨域 cells），无独立请求 |
| `views/topo/TopologyServiceDrillView.vue` | **服务集详情 `/topo/services/:serviceId`**（props: serviceId，路由 title「服务集详情」）：概况栏（成员实例/所在集群 k（域外 m）/缺口 g=虚组数）+ **按集群分组的实例，默认全折叠**（2026-11-09：点击分组头展开/收起单个集群，右上「展开全部 / 折叠全部」一键平铺还原；分组头右侧「查看发布单元 →」@click.stop 直达格子页，缺口组（0 实例）点击仍直接进发布单元空态；**2026-11-28 域口径收敛：缺口组限与服务集同域（`sameTopoDomain`），域外零实例集群不成组；跨域实组保留且分组头带集群域名 chip（跨域运行是设计语义，丢了组与 service.total 对不上）**；**2026-11-28 分组内 TopoInstanceTable 启用勾选列 `selectable=canOperate||canOperateProcess`** — 批量启停/探活与移出同款（组内行全量渲染 ≤600，100 上限由批量条 toast 兜底）；分组 = 集群目录序 + 未指定集群组；共享实例在每个所属组各出现一次；实例拉全 size 200 ×3 页护栏，超 600 截断警告；**「已运行」表头排序 2026-11-10 = 分组内前端排（数据已拉全 ≤600，口径对齐后端 uptimeOrder：asc=startTime 降序、NULL 垫底）**）；**发版联动 (2026-11-09)**：页头「发版」按钮（`release:operate`→ 向导深链）+ 页顶在途发布单 warning alert（单请求客户端过滤在途四态，I3 互斥保证最新一张必在首页）——详见 [`views-release.md`](views-release.md) |
| `views/topo/TopologyCellView.vue` | **发布单元页 `/topo/clusters/:clusterId/services/:serviceId`**（props 双 id）：矩阵格子 / 集群详情 / 服务集详情 三个入口的共同终点；meta 栏（类别/env/状态分布 chips）+ `TopoInstanceTable`（**分页状态在 query `?page=&size=`，**「已运行」排序状态在 query `?order=asc|desc`（2026-11-10，后端 uptimeOrder）** — 从进程详情返回/浏览器后退原样还原，任务详情「返回详情页」经 from=topo&fromId=回程路径）；**空态即缺口**：info alert + 「加入实例」→ bind-batch `mode=svc&serviceId&nextClusterId`（接力预填）；维度不存在（已删）→ not-found 空态；**页头「发版」按钮 (2026-11-09, `release:operate`) → 向导深链带 serviceId&clusterId**（见 [`views-release.md`](views-release.md)）；**2026-11-28 selectable 放宽为 `canOperate || canOperateProcess`**（纯 process:operate 用户也能勾选走批量启停/探活，topo 按钮对其隐藏） |
| `views/topo/TopologyConfigView.vue` | **拓扑目录管理 `/topo/config`（hideInMenu，先例=服务导入）**：三 tab（**业务域**/集群/服务集）纯 CRUD（名称/类别/env/**归属域**/描述 + 删除前置拦截 count>0 双指标文案）；**业务域 tab**：域名/描述/集群数/服务集数（计数可点跳 `/topo?domain=id`），删域拦截带两计数；**集群/服务集 tab**：业务域列 + 勾选批量改归属条（prod 存量归类主路径，domainId 空=未归属）；编辑弹窗加归属下拉（options `topo-domain`）；**reload 恒三查**（两目录+域，只查当前 tab 会让其它徽标为 0，2026-11-09 坑）；**初始 tab 深链 `?tab=service|cluster|domain`**（总览统计卡/管理业务域链接直达，watch query.tab 同步）；**成员实例/未指定集群计数 = 深链按钮** → 对应详情页，不再开抽屉 |
| `views/topo/TopologyBindBatchView.vue` | **批量加入/移出大页（同组件双路由，2026-11-09 拆分：`/topo/bind-batch`=批量加入、`/topo/unbind-batch`=批量移出；op 由 route.path 区分而非 query——面包屑「工作台/服务管理/服务台账/批量加入(移出)」各自正确；均不进菜单，`topology:operate`）**：页头 radio 页内切 服务集/集群（加入/移出两 op 均开放，2026-11-10；replace 保持当前 op 路径，切换剥离维度专属预填 svc=serviceId/nextClusterId/seg、clu=clusterIds 并清勾选；**路由 watcher 必须同时认两条路径** `bind-batch || unbind-batch` —— 只认旧路径就是「切模式要手动刷新才生效」的坑，2026-11-09 实战）；**筛选按模式显隐（2026-11-11）：加入 svc 全隐归属两筛选（可选行=未绑行，筛归属只会筛出置灰行）/ 加入 clu 保留所属服务集（服务集圈定人群是 clu 主流程）/ 移出全留（定位移出对象）；标签筛选全模式常驻**（labelIds 多选 + ≥2 个显示 全部满足/任一满足，口径同清单；后端 labelIds 挂 processId 未绑行照常参与）；keyword 覆盖 进程名/IP/账号/部署路径（2026-11-11 补账号）；**提交流程 = 确认按钮/已选计数 → `TopoBatchSelectionDrawer` 预览 → 抽屉 footer 确认才真正提交**（加入直提 / 移出再弹 topoRemoveTable 逐实例确认框）；svc=unbind 批量接口、clu=逐对 removeTopoMembership + allSettled 失败行进结果表；**列序（2026-11-09 调整）：业务态 / 进程名 / 所属服务集 / 所在集群 / 主机IP / 账号 / 已运行 / 监听端口 / 标签 / 部署路径（末列）**——归属两列紧跟进程名（判断目标），服务集列不带类别 tag；query 支持 `serviceId`/`clusterIds`/`nextClusterId`/`from`/**`seg=unbound`**（总览未加入卡深链，仅 svc 模式生效）；跨页勾选走 sessionStorage `topo-bind-batch-ids`（纳管 id，读后即清，快照先占位、当前页出现时 reload 回填）；结果弹窗 svc+nextClusterId → 「下一步：加入集群 X」接力 replace（relay 固定回 bind-batch 路径） |
| `views/topo/TopoBatchSelectionDrawer.vue` | **已选预览抽屉（2026-11-11）**：确认前最后检查 — 内部搜索（进程名/IP/账号 前端模糊）+ 标签筛选 + 逐行移除 + 清空 + 前端分页 10/页，交互对齐清单批量启停 `BatchSelectionDrawer`；差异：行数据直接来自**勾选快照**（页内已有 ip/username，不需要 host/account 字典 props），已绑实例额外显示归属行（服务集 · 集群）；导出 `TopoSelectionSnapshot` 类型供批量页复用；cap 仅加入模式显示（TOPO_INSTANCE_BATCH_MAX=200） |
| `components/business/TopoInstanceTable.vue` | **详情页共用实例表（2026-11-09 与通用服务清单交集列对齐）**：列=状态（业务态 tag + **候选 N 角标 matchCountBadge** + DEBUG 徽标）/服务名（**el-link → /process/detail/:processId，2026-11-10 起带 `from=topo&fromId=回程路径` — 详情页按钮按回程动态命名「返回发布单元/服务集详情」等（taskFromTargets topo.labelOf）**）/部署主机（**点击弹出部署路径 popover，不占整列**）/启动账号/最近探活（TimeDisplay + 表头问号 tooltip）/**已运行（2026-11-10 `sortable=custom` 三态 — emit `sort-change`(asc|desc|null) 上抛, asc=刚启动在前；数据来自父级不自排**）/监听端口（口径同清单）/标签（彩色 chips）/所在集群 chips；**单个「更多」菜单两层**：进程动作层（启动/探活/优雅·强制停止/优雅·强制重启 —— 确认弹窗/探活 toast/任务跳转与清单同款共用 processActionConfirm 层；异步任务带 `from=topo&fromId=回程路径`）+ 拓扑登记层（调整所在集群/调整服务集/移出本集群(currentClusterId 才显示)/移出服务集）；权限门控分离：进程动作=process:operate、拓扑登记=topology:operate，都没有则整列隐藏；`selectable` 勾选批量条（**2026-11-28 方案 X 重排 (SPEC_TOPO_BATCH_BAR_UX §4)：按后果从轻到重分区「探活/启动 │ 停止/重启 │ 移出▾下拉 │ 清空」，中性容器去红底、摘要「已选 N 个实例 · M 台主机」(去重 ip 口径与确认弹窗同源)、无尾部提示文字（后果说明由各确认弹窗承载）；移出两变体收进 danger 下拉 (click 触发、红字菜单项、无 currentClusterId 时「移出本集群」不渲染)，确认改走关键词弹窗 `confirmDeleteWithKeyword(keyword=「移出」)` + `removeKeywordConfirmMessage` 明细表合并单弹窗（门槛分层原则：仅无参数的批量移出加关键词，启停重启参数弹窗即门槛不叠加，行内单实例移出保持轻确认框）；启停重启挂清单 `ProcessBatchConfirmDialog` 复用（force/观察窗/debug 控件同源），**提交键是 processId 不是 instance id**，`batchCandidateByState` 只按业务态预筛（topo 行无 matchPatterns，start 无特征行交后端 skipped），上限 100、skipped toast 前 3 条口径同清单、`goTask` from=topo 回程；**批量探活无后端端点——前端 8 并发池逐条调同步 health-check**，聚合 toast（PROBE_STATUS_LABEL 分桶）后 emitChanged；勾选快照含 processId/业务态/ip；canSelect = selectable && (topology:operate 或 process:operate 任一)，纯 process:operate 用户也能勾选（topo 按钮对其隐藏））；`paged` 受控分页（翻页 emit `page-change` 带 `{current|size}` patch 由父级写 query 重查）；写成功统一 emit `changed` |
| `components/business/TopoClusterAdjustDialog.vue` | **调整所在集群对话框**：多选集群（options 通道 topo-cluster）→ 按勾选差量 add/remove（幂等提示「不会产生重复记录」）；从目录页抽屉上移收编 |
| `components/business/TopoBindDialog.vue` | **调整服务集对话框**（单实例换归属，集群不动）——清单「更多 → 调整服务集」与详情实例表共用；服务集下拉走 `/options` 通道 type=`topo-service` |

### 通用服务清单联动（`views/process/ProcessListView.vue`，增量改造）

- **所属服务集列**（`canViewTopo`=`topology:view`）：每页一次 `GET /topo/instances/page?processIds=a,b&bound=true`（**csv 拼接**；**bound=true 必须显式传** — page 缺省是「全部」）批量反查回填 `topoMap`。
- **行操作（收敛后）**：已绑行「更多 → 调整服务集」（TopoBindDialog）仅此一项；**加入走批量栏、移出统一详情页**（行级入口已删）。
- **批量模式底栏**：`加入服务集` + `加入集群` 双按钮（清单侧唯一加入入口，勾选经 sessionStorage 带入批量页）。
- **深链**：`/process/list?keyword=xxx` 预填关键字。
- **服务详情页联动（2026-11-10, ProcessDetailView 增量）**：基本信息尾部「所属服务集/所在集群」两格（`topology:view` 反查，同清单列通道；中间试过单格合并因拥挤被否，终稿两格 + chip 收紧为 el-tag 尺寸）——服务集/集群名渲染为可点击 chip（图标+底色+hover 反馈）直达台账详情页；未绑「去加入」sessionStorage 接力批量页；**纯只读 — 调整/移出入口一律收敛在台账页**（清单行级「调整服务集」为既有豁免）。

### 坑与不变量

- **转置不变量（2026-11-08 修复集群视角全坏的根因）**：`cellMap` 一律以 `${serviceId}|${clusterId}` 取格；行列语义换算只发生在 `TopologyOverviewView` 的 `rowCell` / `slotLabel` / `goCell` 三个函数（`view==='clu'` 时参数对调），模板永远传 `(row.id, col.id)`。**新增加格子相关函数时必须走这三个口，禁止在模板里直接拼 cellMap 键**。
- `TopoOverviewVO` 嵌套类型（ServiceRow/ClusterCol/Cell）在 `api/topo.ts` 手动 `R<>` 剥可选性——`R<T>` 只剥顶层，嵌套数组仍是原始 schema；且 **overview VO 不含 description**（详情页概况栏别引用它，需要描述去 `/topo/config` 数据）。
- el-table 作用域插槽的 `row` 是 `DefaultRow`——**模板内调用行级函数必须 `row as TopoInstanceVO`**；`@selection-change` 入参按 `unknown[]` 接再断言。
- `TopoInstanceTable` 分页是**受控 props 模式**：`:current-page` + `@current-change` → emit `page-change` 由父级改自己的 page ref 重查；不要 `v-model` 绑 props 派生值（vue/no-mutating-props）。
- **批量页勾选 = 快照 Map（2026-11-11 重构）**：`selectedMap: Map<processId, TopoSelectionSnapshot>`，勾选时整行留影（processId/instanceId/业务态/ip/账号/标签/归属）——预览抽屉跨页回显与移出确认框都吃快照；`selectedIds`（processId 集）与 `selectedInstanceIds`（已绑行的 instanceId 集）均从快照派生，**不要再建平行 Set**（旧双轨 Set+SelectedMeta 已删）。快照 instanceId='' = 未绑（加入 svc 合法 / 移出链路跳过）。
- 批量页与清单反查共用 `instances/page` 的 **bound 三态**（不传=全部 / true=仅已绑 / false=仅未绑）、`unclustered=true`；批量加入集群入参是**纳管 id（processIds）**而非 topo_instance.id（服务层经 `uk_process_id` 解析）。
- **监听端口列渲染收编（2026-11-11）**：`TopoInstanceTable` 与批量页的端口列都是 `components/business/ListeningPortChips.vue`（深色 mono chip + 蓝色 +N + 内置 PortsDialog，与清单/详情同源）——**别再手抄 chip 模板**，旧 plain tag 视觉与批量页「无监听端口」旧口径即手抄漂移产物。
- 两动作拆分（2026-11-08）：加入服务集（bind）与加入集群（batch-clusters）两条链路；bind 的 `clusterIds` 参数保留但传空数组。
- **业务域切片（V35, SPEC_SERVICE_DOMAIN）**：域是矩阵页的正交筛选（query `?domain=`），切域重取 overview、行列双向收敛；"未归属"是虚拟桶（value=`unassigned`），不作为真实域出现在选择器列表；单域视图的跨域格子由后端隐藏并回 `outOfDomainCount`（**2026-11-28 起双向计数**：本域服务集×域外集群 + 域外服务集×本域集群；alert 文案方向中性，未归属视图前缀自适应），前端只渲染提示条（点"切换全部域"清 domain query）。config 页 tab 扩为三值含 `domain`，批量改归属清空时传 `domainId: undefined`（不是 null，schema 是 optional string）。
- **详情页缺口限同域（2026-11-28 收敛，两 drill 页统一口径）**：缺口只在"同域"网格里定义（= 单域矩阵该行/列的空洞），判定走 `api/topo.ts` `sameTopoDomain`（域 id 相等，双方均未归属也算同桶）；跨域真实部署（实卡/实组）**永远保留展示**并打域名 chip + 统计单列（域外 m），藏了就和成员实例数/service.total 对不上。两页都调**全局** overview 客户端过滤——后端 domainId 切片会把跨域 cells 丢掉，恰好不满足"实卡全保留"，别改成带 domainId 调。
- **台账批量进程操作（2026-11-28）**：提交键是 **processId**（后端 `/process/{op}/batch` 吃 processIds，topo 行的 `id` 是实例 id 不能传）；预筛走 `batchCandidateByState`（只看业务态——`isBatchCandidate` 的 requirePatterns 需要 matchPatterns，topo 行没有，start 无特征行交后端 skipped）；批量确认弹窗复用清单 `views/process/ProcessBatchConfirmDialog.vue`（props 纯数字/枚举与数据源解耦）；`ProcessBatchSubmitVO` 嵌套 `task.id` 未被 `R<>` 剥可选性（"R 只剥顶层"坑的又一实例），跳转前要判空。批量探活**没有后端端点**（health-check 仅单条同步）——前端 8 并发池逐条调 + 聚合 toast，将来要"关页不等待"再立项任务化。
- gen:api 需要活后端 + admin 凭据；**改过后端 DTO 必须重跑 gen:api 再动前端**（本轮无后端改动，未跑）。
- 菜单断言：`navigation.test.ts` 有专门的「服务台账」describe（TOPO_VIEW_PERMS = USER_PERMS + topology:view）——改路由 meta.menu / title 需同步。

---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端契约：[`../backend/topology.md`](../backend/topology.md)
- 设计决策与发版铺垫：`docs/SPEC_SERVICE_TOPOLOGY.md`
- 业务域设计：`docs/SPEC_SERVICE_DOMAIN.md`
- 进程清单页：[`views-process.md`](views-process.md)
