# 前端状态与常量 — `composables/` + `stores/` + `constants/` + `types/`

> **代码位置**：`stonePlusWeb/src/composables` + `.stores` + `.constants` + `.types`
> **职责**：Pinia store、组合式函数、枚举元数据（含 `_META` 中文 label + Element Plus 映射）与 TS 类型。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `composables/` + `stores/` + `constants/` + `types/`

| 文件 | 作用 |
|---|---|
| `composables/useTaskPolling.ts` | 任务轮询 hook：定时拉 `getTaskDetail`，遇终态自动停；`TaskDetailVO` 为 `{ task: TaskVO }` 包装，status 在 `.task` 下；返回 `data/error/loading/start/stop/refetch` |
| `composables/useFileDistPolling.ts` | **文件分发轮询 hook (V22-V24, 2026-10-16)**: 镜像 `useTaskPolling` 的终态自停模式, 但一次 tick 同时拉任务详情 + **全量行集** (Promise.all, 单任务护栏 100 行一次拉全前端过滤); 间隔默认 2s (与后端进度回写节流 2s 对齐); **速度/ETA 由两次轮询的字节差分在前端算** (零后端成本, 展示时标"估算") — `speeds` 为 rowId→B/s 的 Map, 无上轮样本或字节数未变则不估; 任务到终态自动停 + onUnmounted 兜底清理 |
| `composables/useReleasePolling.ts` | **服务发版轮询 hook (V36, 2026-11-09)**: 镜像 `useFileDistPolling` 终态自停; 一次 tick 拉 task+batches+rollback summary + 全量行 (cap 200); 页面契约见 [`views-release.md`](views-release.md) |
| `composables/useOptions.ts` | **引用数据通道 composable（2026-11-05，配 `api/options.ts`，契约见 [`../backend/option.md`](../backend/option.md)）**：`useOptions(type, params)` params 支持 ref/getter 自动重查；5 个类型化封装 `useHostOptions(scope?)` / `useAccountOptions(hostId?)` / `useHostLabelOptions()` / `useAccountLabelOptions()` / `useProcessLabelOptions()`（attrs 窄化）；新增下拉/选机场景一律用它，禁止直连域内 page/list |
| `composables/useErrorHandler.ts` | 业务统一调用 `handle(error, { silent?, silentCodes?, fallback? })`；silent 用于表单自展示，silentCodes 用于业务码黑名单；拦截器**不再**自动 toast，避免与业务 catch 重复弹 |
| `composables/useClipboard.ts` | `copyToClipboard(text)` 纯函数：`navigator.clipboard.writeText` 优先，旧浏览器/HTTP fallback `execCommand('copy')`（公共 `execCommandCopy` 降级实现；**⚠️ 降级路径 `ta.select()` 会抢 DOM 焦点 — 复制完必须还原 `activeElement`（2026-11-15 修：不还原则焦点落 body，终端场景词粘上了键盘却没反应，用户得再点一下；HTTP 无 clipboard API 时每次选中复制都走此路径），单测锁焦点还原契约**）；空内容 warning、成功 success、失败 error 均显式提示（高敏场景防误以为成功）；**`copyTextSilently(text)` 静默版 (终端"选中即复制"用) — 全程不弹 toast（拖选高频触发会刷屏），失败静默 false，单测 `useClipboard.test.ts` 锁静默契约** |
| `stores/auth.ts` | Pinia 鉴权 store（token/currentUser/**permissions: string[]（SPEC_PERMISSION_SYSTEM §6 — 登录响应 / `/auth/me` 下发）**/initialized + login/register/logout/fetchMe/restore 等；localStorage `stone-plus:auth` 只持久化 token+user）；**权限判定唯一入口 `hasPermission(perm)`**（数组包含判断, **无 ADMIN 特判 — 继承链后端已展开**，`hasRole/hasAnyRole` 已删）；**`restore()` 有 token 即存 `readyPromise`，守卫首次导航 `await auth.whenReady()` 后再判定**（防 permissions 未就绪误判 403 卡死——e2e 抓到的真实竞态）；**待审批判定看 `user.status==='PENDING_APPROVAL'`（2026-11 角色 v3: user.role 列已删, 登录/me 改发 `roles: string[]`, 仅展示/徽标用途不构成判定）** |
| `stores/settings.ts` | Pinia 全局设置 store；`timezone` ref + `setTimezone()`；**`copyOnSelect` ref + `setCopyOnSelect()` (2026-11-10 终端"选中即复制 + 双击粘贴"一体开关, **默认开** — 显式持久化过 false 的用户尊重其选择保持关)**；localStorage key `stone-plus:settings` 持久化, **老数据缺 copyOnSelect 字段 → `?? false` 兜底** |
| `stores/processBatch.ts` | **服务批量操作已选集合 store (2026-10-27)**: `currentOp` + `selections`（id → 行快照 name/状态/主机/账号/标签/特征）— 勾选跨页保持的单一状态源（表格/抽屉/底栏三处共享）; `check/uncheck/toggle/clear` 上限 100 截断; **`checkMany`（全选本页/全选筛选结果共用入口: 逐行候选门 + 上限截断, 返回 added/skippedState/skippedPatterns 供 toast 分型）2026-10-27**; **`setOp` 按新操作候选矩阵静默裁剪已选**（防混进不支持的状态）; `enterBatchMode/exitBatchMode` 清残留（batchMode ref 本体在视图层，两者成对调用）; 单测 `processBatch.test.ts` |
| `constants/processBatch.ts` | **批量操作元数据 (2026-10-27, 前端单一真相源)**: `PROCESS_BATCH_OP_META`（4 op 的 label/候选态/tagType/help）+ `PROCESS_BATCH_OP_ORDER` + `batchOpCount`（chip 计数 = 候选态求和）+ `isBatchCandidate`（行勾选可用性, 含 requirePatterns）+ **`matchCountBadge`（状态列候选角标 2026-10-27: 仅 DRAFT/READY/UNTRACKED 且 lastMatchCount 有值时显示 候选 0=danger/1=success/N=warning — 批量绑定未达成的服务业务态不变, 角标即结果; ACTIVE/STOPPED/FAILED 不显示防陈旧快照误导）**; **候选矩阵必须与后端 `ProcessBatchSupport` 冻结矩阵一致**（后端为权威 — 不一致最多提交时 skipped）, 单测 `processBatch.test.ts` 锁矩阵与角标 |
| `constants/api.ts` | `API` 路径常量表（与后端 Controller 映射），含 `(id) => ...` 动态段；**2026-11-08 加服务拓扑 17 路径** `TOPO_OVERVIEW` / `TOPO_CLUSTER|SERVICE_*` / `TOPO_INSTANCES_*`（详见 [`views-topo.md`](views-topo.md)）；**2026-10-16 新增文件分发十路径** `FILE_DIST_TEMPLATE` / `FILE_DIST_IMPORT` / `FILE_DIST_TASKS` / `FILE_DIST_TASK_GET(id)` / `FILE_DIST_PREFLIGHT(id)` / `FILE_DIST_ROWS(id)` / `FILE_DIST_SUBMIT(id)` / `FILE_DIST_ROW_GET(id,itemId)` / `FILE_DIST_CANCEL(id)` / `FILE_DIST_DELETE(id)`；**2026-10-27 新增服务批量操作四路径** `PROCESS_BATCH_START/STOP/RESTART/BIND`（三段式 `/process/{op}/batch`） |
| `constants/enums.ts` | 所有枚举的 `as const` 元数据：`HOST_STATUS` / `ACCOUNT_TYPE` / `TASK_STATUS` / `TASK_TRIGGER_REASON`（9 个）/ `IMPORT_*` / **`FILE_DIST_*`（V22-V24 八组: TASK_STATUS/ITEM_STATUS/PREFLIGHT_STATUS/SRC_LOCATION/SRC_TYPE/EXIST_POLICY/STAGE + 终态集，详见 [`state-constants.md`](state-constants.md)）** 等；每个枚举配 `_META` 记录中文 label + Element Plus tagType。另有 `canElevate(type)`（V13.5）——账号能否提权，与后端 `FileScope#sudoCapable` / systemd 30_093 同口径（只看账号类型，不做运行时探测）；它是置灰依据而非门槛（后端每次请求独立复核） |
| `constants/timezones.ts` | 13 个常用 IANA 时区列表 + `DEFAULT_TIMEZONE = 'Asia/Shanghai'` |
| `types/api.ts` | 后端统一包装类型：`Result<T>` / `PageResult<T>` / `PageQuery`（对齐后端 record）+ **`LabelMatchMode` ('ALL'\|'ANY', 2026-09-09 四列表页标签筛选语义开关, 对齐后端 common/enums/LabelMatchMode)** |
| `types/swagger-ui-dist.d.ts` | swagger-ui-dist 最小类型声明（npm 包无自带 .d.ts；仅覆盖本项目用到的 `SwaggerUIBundle` API 面，按需扩展） |

## `constants/enums.ts` 元数据详表

| 枚举 | 成员数 | 用途 |
|---|---|---|
| `HOST_STATUS` | 4 | 主机验证/采集状态徽标 |
| `CREATED_SOURCE` | 3 | 主机创建来源 |
| `ACCOUNT_TYPE` | 4 | 账号权限类型（Root / 免密 Sudo / 需密 Sudo / 普通） |
| `CHECK_RESULT` | 2 | 校验/采集的成功与失败 |
| `CHECK_TYPE` | 3 | 账号历史日志分类 |
| `FAILURE_CATEGORY` | **11** | SSH 失败分类（10 分类 + `UNKNOWN` 兜底；`AUTH_FAIL`/`NETWORK_ERROR`/`TOO_MANY_AUTH_FAILURES`/`PASSWORD_EXPIRED`/`CONNECT_TIMEOUT`/`COMMAND_TIMEOUT`/`NO_PRIVILEGED_ACCOUNT`/`COMMAND_FAILED`/**`NOT_EXECUTED`（"未执行" info 级，2026-09-11：死线打穿/取消未轮到执行，仅 item 表有，不写 last_check_*）**/**`STATE_UNKNOWN`（"结果未知, 需人工核实" warning 级，2026-09-17：仅 changePassword 产生 — 命令报成功但 shadow 指纹未变；文案不能写成普通失败，否则用户会直接重试而现状可能已经改了）**）— 校验/采集失败原因细分 + `CheckStatsVO` 柱状分类 + 任务筛选栏；CheckStatsCard 对后端暂无的统计字段（notExecutedCount）兜底 `?? 0`；**`FAILURE_CATEGORY_ORDER` 无类型约束（漏项 TS 不报错），由 `constants/enums.test.ts` 盯住** |
| `TASK_STATUS` | 7 | 任务运行生命周期（终态集合见 `TASK_TERMINAL_STATUSES`） |
| `TASK_TRIGGER_TYPE` | 3 | 任务触发方式 |
| `TASK_TRIGGER_REASON` | **13** (后端 13 值: 7×MANUAL + 2×AUTO + 3×IMPORT + 1×SCHEDULED) | 任务触发原因，附中文 `verb` 与 `label`；**2026-09-17 补齐并新增**: 加 `MANUAL_HOST_CHANGE_PASSWORD`（主机侧改密, SPEC_CHANGE_PASSWORD D14）, 同时把此前只映射 9 个的缺口补上（`MANUAL_PROCESS_OP` / `MANUAL_SYSTEMD_OP` / `SCHEDULED_CRON` —— 之前这几类任务在审计/任务列表会回退到枚举名原文）。完整性由 `constants/enums.test.ts` 锁住 |
| `IMPORT_TASK_STATUS` | 5 | 账号导入任务的整体结果 |
| `IMPORT_ROW_STATUS` | 4 | 账号导入行级结果 |
| ~~`USER_ROLE`~~ | — | **已退役（2026-11 角色 v3 两层模型）**：GUEST/USER/POWER_USER 内置角色、后端 `UserRole` 枚举与 `user.role` 列全删；替代 = `constants/roles.ts`（`ROLE_ADMIN` / `HIGH_RISK_ROLES` / `SENSITIVE_ROLE` + 12 个预设角色码投影，**纯前端展示/徽标置灰用途，绝不参与授权判定**——判定一律 `hasPermission`） |
| `USER_STATUS` | 3 | 用户状态（PENDING_APPROVAL / ACTIVE / LOCKED，镜像后端 `UserStatus`） |
| `LOGIN_FAILURE_REASON` | 3 | 登录失败原因（USER_NOT_FOUND / PASSWORD_INCORRECT / USER_LOCKED，审计日志用） |
| `LOGOUT_REASON` | 5 | 登出/踢出原因（用户主动 / 管理员强制 / 改密 / 改 profile / admin 重置密码；**后端另有 `ADMIN_BATCH_KICK` 批量踢出，前端未映射**） |
| `PROCESS_BUSINESS_STATE` | 6 | 进程纳管 6 业务态（DRAFT/READY/ACTIVE/**UNTRACKED**/STOPPED/FAILED）徽标 — 按钮可用性唯一依据（v2 新增 UNTRACKED 追踪丢失） |
| `PROCESS_ENTRY_MODE` | 2 | 纳管入口（纳管已运行 / 纳管后启动） |
| `LAST_CHANGE_CODE` | **17** (含 v1 遗留 `@Deprecated START_MATCH_READY`) | 进程状态变更原因（详情页"最近变更"卡片展示；v3 新增 START_MATCH_ACTIVE 启动后自动绑定 / START_PRE_MATCH_READY 预匹配发现已在运行；v2 新增 STOP_VERIFY_FAILED / PROCESS_DRIFT_MULTI / BIND_REBIND_DRIFT；START_MATCH_READY 保留为 v1 遗留兼容展示） |
| `SYSTEMD_SERVICE_STATE` | 7 | systemd 服务 7 业务态（UNKNOWN/RUNNING/STOPPED/FAILED/TRANSIENT/**AUTO_RESTARTING**/UNTRACKED，V10；AUTO_RESTARTING 870ec8e 新增，SubState=auto-restart 反复崩溃重启循环永不收敛）徽标 — 按钮可用性按后端 actionable() 语义（UNKNOWN/AUTO_RESTARTING/UNTRACKED 仅可探活） |
| `SYSTEMD_ENTRY_MODE` | 2 | systemd 纳管入口（EXISTING 纳管远端已有 / TO_INSTALL 先录入后安装；仅记录入口不影响状态机） |
| `SYSTEMD_CHANGE_CODE` | **30** (4 START + 4 STOP + 4 RESTART + 2 SYNC 成功值 (OK/UNTRACKED, **SYNC 的 REJECTED 归在失败族**) + 4×4=16 失败族含 SYNC_REJECTED) | systemd 变更原因详情页"最近变更"展示 |
| **`CPU_CORE_BUCKETS` / `MEMORY_BUCKETS` / `DISK_BUCKETS`**（非枚举，属"清单型常量"） | 6 / 6 / 6 | **工作台主机面板三张分桶图的档位单一真相源** (2026-09-21)：每项 `{ key, label }`，**数组顺序 = 渲染顺序 = 规格由小到大**（按数量排序会打散梯度，那是这三张图唯一的阅读价值）；`key` 必须与后端 `HostMapper` 的 `CASE WHEN ... THEN '<key>'` **逐字一致** —— 这条接缝两端都是裸字符串、**无任何类型约束**，写歪一个字只会让那一档静默消失，故由 `enums.test.ts` 逐字锁定。边界按生产实测值域定（核数 16~128 **无小规格机** / 内存 62.8G~765.6G / 磁盘 310G~112T），并**取在标称规格之间的空隙**（`free -m` 比标称少约 2%、磁盘"标称 TB"折 GiB 少约 7%）。`UNKNOWN` 档 = 未采集主机，是一档**真实数据**而非"缺组" |
| `FILE_DIST_TASK_STATUS` | 7 | 文件分发任务态（DRAFT/PENDING/RUNNING/SUCCESS/PARTIAL/FAILED/CANCELLED）徽标；**终态集 `FILE_DIST_TASK_TERMINAL_STATUSES`**（SUCCESS/PARTIAL/FAILED/CANCELLED，与后端 `isTerminal()` 对齐）。⚠️ SUCCESS 文案刻意是「**有效行全部成功**」而非「成功」—— 终态统计口径 = 参与执行的行（无效行未执行、策略跳过行按配置未传输），写"全部成功"会被误读成 100 行都分发了 |
| `FILE_DIST_ITEM_STATUS` | 7 | 文件分发行态（INVALID/PENDING/RUNNING/SUCCESS/SKIPPED/FAILED/CANCELLED）徽标；**INVALID 与静态校验失败同池**（统一走"跳过无效行"门槛） |
| `FILE_DIST_PREFLIGHT_STATUS` | 3 | 预检态（NONE/PASSED/FAILED）；NONE = 从未预检 → 后端拒绝提交执行 |
| `FILE_DIST_SRC_LOCATION` | 2 | 源位置（REMOTE/LOCAL）— LOCAL = 平台本机，源主机IP/账号必须留空 |
| `FILE_DIST_SRC_TYPE` | 2 | 源类型（FILE/DIR）— DIR = 平台自动打包传输后自动解包；两种模式目标路径填法一致 |
| `FILE_DIST_EXIST_POLICY` | 3 | 目标已存在策略（SKIP/OVERWRITE/BACKUP_OVERWRITE）；**目录模式仅支持 SKIP/BACKUP_OVERWRITE**（OVERWRITE 对目录会"塞进去"而非替换） |
| `FILE_DIST_STAGE` | 14 | 行执行阶段（PARSE/PRECHECK/RECHECK/PACK/SOURCE_MD5/SKIP_CHECK/MKDIR/PRE_SHELL/TRANSFER/VERIFY/BACKUP/MOVE/UNPACK/POST_SHELL）；**PARSE/PRECHECK 仅作 fail_stage 值**（这两类行不进执行状态机），`FILE_DIST_STAGE_META` 是 `Record<..., string>`（阶段名非徽标，无 tagType） |

| `TOPO_SERVICE_CATEGORY` / `TOPO_CLUSTER_ENV` / `TOPO_INSTANCE_STATUS` | 6 / 5 / 2 | **服务拓扑 (V32, 2026-11-08)** 镜像后端枚举: 服务集类别 / 集群环境（**纯备注属性不做预览筛选**）/ 实例启停; 另有 `TOPO_SLOT_RED_STATES`(FAILED/UNTRACKED) / `TOPO_SLOT_YELLOW_STATES`(STOPPED/DRAFT/READY) 覆盖视图槽位点色键集; **用户术语=服务集（非「服务」，避免与通用服务混淆）**, 全表见 [`views-topo.md`](views-topo.md) 术语表 |
| `RELEASE_TASK_STATUS` / `RELEASE_ITEM_STATUS` / `RELEASE_STAGE` / `RELEASE_ERROR_CATEGORY` / `RELEASE_TASK_KIND` / `RELEASE_BATCH_STATUS` | 9 / 6 / 7 / 18 / 2 / 6 | **服务发版 (V36, 2026-11-09)** 镜像后端枚举; 另有 `RELEASE_TASK_TERMINAL_STATUSES` / `RELEASE_ITEM_TERMINAL_STATUSES` / **`RELEASE_TASK_IN_FLIGHT_STATUSES`**（PENDING/RUNNING/WAIT_GATE/PAUSED = 后端 I3 互斥口径）三个 `ReadonlySet`; `RELEASE_STAGE_META` 是 `Record<..., string>`（阶段名非徽标, 同 FILE_DIST_STAGE）；**术语红线（发布单/批次/闸门/落位/探测, 禁「任务/job/灰度组」）见 [`views-release.md`](views-release.md)** |

所有枚举通过 `EnumMeta { label, tagType }` 暴露给 `StatusTag` / `TaskStatusBadge`，避免 UI 重复拼接文案。


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 前端 API 客户端：[`api.md`](api.md)
- 前端通用工具：[`utils.md`](utils.md)
- 前端页面 — 进程纳管与 systemd：[`views-process.md`](views-process.md)
