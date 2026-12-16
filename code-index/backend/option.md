# 引用数据统一查询通道 — `option/` + `host/option/` + `process/option/`

> **代码位置**：`io.github.alablan.stoneplus.option`（SPI + Controller + Registry）+ 各域 `*/option/`（Provider 实现）
> **职责**：下拉框 / 选机选账号抽屉 / id→展示名映射所需的**轻量引用数据**的唯一查询入口（SPEC_OPTION_CHANNEL，2026-11-05 落地）；域管理数据（全字段明细）仍走各域 page/get（`*:view` 点不变）。
> **背景**：菜单驱动角色（如 SERVICE_OPERATOR 只有 systemd/process 点）进页面后跨域引用接口 403 —— 病根是「每域一个 `*:view` 管所有读」。本通道把「引用读」从各域 `:view` 里拆出，挂 `option:read`（BASE 种子，7 岗位角色经 g 继承自动获得；OPS_READONLY/FULL_OPERATOR 直接 p 行）。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 契约与不变量

| 项 | 内容 |
|---|---|
| 端点 | `GET /options/{type}`（查询）+ `GET /options`（通道目录：type / supportedFilters / cap / keywordHint，供调试与前端契约反查）；类级 `@RequiresPermission("option:read")` |
| 固定键 | `keyword` / `ids`（重复参数，`?ids=a&ids=b`，**优先于 keyword/filters**，已选回填用）/ `page` / `size`（**传任一即分页**，返回 `PageResult`；都不传返回全量 `List`，硬上限 `OptionProvider.CAP = 1000` 由 `OptionQuery.shape` 统一截断/切片） |
| 其余参数 | 一律进 `filters: Map<String,String>`，**必须命中 provider 声明 `supportedFilters()` 否则 `BAD_REQUEST(10_000)`**（`ResultCode` 无 PARAM_INVALID，取最接近语义；遵循仓库约定 HTTP 200 + body code） |
| 响应形状 | `OptionItemVO(id, label, subLabel?, status?, attrs: Map)` — **attrs 白名单见各 Provider `toItems`**（host: osType/labelIds；account: accountType/hostId/labelIds；label: color；process: 纳管状态字段） |
| **白名单 fail-closed** | Provider 逐字段显式构造 `OptionItemVO`，**禁止 map 全量拷贝实体/VO** —— 新增域字段默认不出现在通道（漏配方向是"少显示"而非"泄露"） |
| **attrs null 值剔除 (2026-11-08)** | `OptionItemVO` 构造时**剔除 null 值条目**（`Map.copyOf` 拒 null —— 线上炸过：env 未填的集群 → `/options/topo-cluster` NPE）；可空字段（env/osType/color/...）"未填" 与 "不存在" 对前端等价（`attrs.env ?? undefined`）。**新 provider 写法：可空字段条件 put，不要 `x == null ? null : x` 三元塞 null**（老 provider 里的三元是死代码 + 潜伏雷，依赖 VO 兜底） |
| 启动校验 | `OptionProviderRegistry` **构造期**校验（非 ApplicationRunner）：type kebab/唯一、supportedFilters 非空、bean ≥1，违例拒启；新增 type = 实现一个 `OptionProvider` bean，权限/目录/前端自动就位 |
| 类型目录（10 个） | `host`（filters: scope=ENABLED\|COLLECTABLE 合并老 `/host/list` 与 `/list/collectable`、status、labelIds）、`account`（hostId/accountType/keyword/labelIds/labelMatch）、`host-label` / `account-label` / `process-label`（keyword）、`process`（hostId，缺省返回空集 fail-closed）、`topo-cluster` / `topo-service`（keyword；V32 服务拓扑，attrs: env / category）、`topo-domain`（keyword；V35 业务域，attrs 空）、`release-artifact`（serviceId/keyword；attrs.source 可辨影子） |
| **domainId 特殊值 NONE (2026-11-24)** | `topo-service` 的 `domainId` filter 支持 `NONE` = 只出未归属服务集（`domain_id IS NULL`）——供发版建包「选未归属 → 下拉出未归属服务集」级联；普通域 id 语义不变。前端域下拉 = `topo-domain` options + 手工加「未归属」选项（value=NONE） |

## 坑

- **全量字典 CAP=1000 静默截断（2026-11-13 生产事故）**：生产账号 1006 > CAP，`GET /options/account` 全量按 ip+username 排序截前 1000，尾部 6 个账号（含 203.0.113.20 kefu-01）在字典不可见 → 前端 id→名映射 miss 把 accountId 渲染成裸 id。**三条铁律**：① 展示字段（id→名回显）一律**后端 VO 直带**（ProcessManagedVO/SystemdServiceVO 的 username/hostIp 先例，Controller 批量补齐防 N+1），不依赖全局字典；② 候选可能破几百的下拉走 **keyword 远程搜索**（ProcessListView 启动账号筛选先例，已选值经 `ids` 回填并入候选防 label 丢成裸 id）；③ `ids` 过滤器在 shape 截断**之前**作用于全量 base，**不受 CAP 限制**（回填逃生门）。分页救不了破线（数据面先被 CAP 截断再切片）。
- **老 `{id}` 路径变量兜底**：老 7 端点（`/host/list`、`/host/list/collectable`、`/accounts/dict`、三 label 的 `/list`、`/process/list`）已删除，但 `/host/list` 这类 URL 会命中 `@GetMapping("/{id}")` 返回「主机不存在(30_000)」业务码（HTTP 200）——是预期行为不是漏删；Controller 映射 grep 才是判据。
- **`OptionController` 返回 `Result<Object>`**：单端点双形态（List / PageResult）springdoc 无法静态表达 → `schema.d.ts` 里通道仅有端点形状、无 VO 组件；**前端 `api/options.ts` 的手写类型是唯一契约**（gen:api 不会覆盖它）。
- **序列化**：`ids` 必须拼重复参数（axios 默认序列化成 `ids[]=` Spring 不识别，前端自管 URLSearchParams）；`labelIds`→csv。
- service 层查询逻辑保留（`IHostService.list/listAllCollectable`、`IHostAccountService.listSimple`〈原 listDict 改名〉、三 label `service.list()`）——Provider 复用它们做内存塑形，**AccountExportService 还在用 label service.list()，别删**。
- `AccountDictVO` 已删除；`/host/filter-options`（主机资产页架构/发行版候选）**不属通道**——它是 host:view 域内筛选数据，保留。

**测试**：`option/OptionProviderRegistryTest`（单测：type 重复/非法/空 filters 拒启）；`it/option/OptionApiIT`（SERVICE_OPERATOR 用户 200 且响应无明细字段、未知 filter 10_000、目录 9 类型、零绑定用户 403）；`PermissionSeedMatrixIT`（12 角色 × 39 点）守种子。

## 相关文件

- 路由表：[`README.md`](../README.md)
- 鉴权与种子（`option:read` 挂载点）：[`auth-user.md`](auth-user.md)
- 决策记录：[`../crosscutting/decisions-core.md`](../crosscutting/decisions-core.md)
- 前端通道与 useOptions：[`../frontend/api.md`](../frontend/api.md)（`api/options.ts`）
