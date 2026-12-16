# 前端页面 — 服务集重启（独立功能）

> **代码位置**：`stonePlusWeb/src/views/restart/`
> **职责**：重启单列表 / 两步向导 / 重启单详情（三胶囊阶段链）。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。后端契约见 [`../backend/restart.md`](../backend/restart.md)。本文件只记「源码里读不到的东西」。

---

## 页面

| 文件 | 作用 |
|---|---|
| `RestartListView.vue` | 重启单列表 + 「新建重启」入口。状态筛选前端做；**在途态（RUNNING）10s 低频轮询、全终态自停**（同发版列表模式）。终态单仅可删除。`restart:operate` 控制操作列可见 |
| `RestartWizardView.vue` | **两步**（发版四步砍两步）：① 选服务集 + 范围三档（全部/按集群多选/自定义实例——复用发版 `releaseWizard.ts` 的 buildUnitBatches 工具）→ ② 滚动间隔 + 启停策略 + 只读单元预览 + 冻结确认。**无选包步、无落位探测步**（重启不动文件）。深链 `?serviceId&clusterId` 预选（服务集切换即重置范围重拉实例）；每步门控。确认框带「重启期间服务不可用」提示 |
| `RestartDetailView.vue` | 操作条（开始重启/取消/删除，按状态机门控）+ 总进度带 + 批次进度 chip + 行状态表。**行末「详情」开右侧抽屉**：实例身份 + **三阶段胶囊链**（STOP/START/VERIFY，`stageStatesJson`，2s 轮询，空心=待执行、失败带 errorMessage）+ 进程信息抽屉（挂 process 域 `getProcess`/`healthCheckProcess`）+ 命令日志（stdout/stderr 分区同显）。抽屉缓存口径同发版详情 = `shouldRefetchRowDetail`（无缓存/RUNNING/状态推进重取，同终态用缓存）+ 在途行抽屉常开 2s 定时重取 + 行对象从轮询 items 实时派生。页头副标题 = 服务集 · 范围摘要（复用 `buildScopeSummary`） |

## 契约与坑

- **类型不来自 schema.d.ts**：新端点不在 gen:api 产物里，`api/restart.ts` 的 VO 类型手写（对齐后端 record 字段名）；后端改契约时这里要手工跟。
- **枚举常量**：`RESTART_TASK_STATUS_META`（6 态）/ `RESTART_ITEM_STATUS_META`（6 态，无 DISTRIBUTED）/ `RESTART_STAGE_META`（3 阶段）/ `RESTART_TASK_TERMINAL_STATUSES` / `RESTART_TASK_IN_FLIGHT_STATUSES`（只有 RUNNING，单段模型）。`RELEASE_STOP_MODE_LABEL`、`ROLLING_INTERVAL_LABEL` 与 `RELEASE_ERROR_CATEGORY_META` 复用发版常量（域同源）。
- **阶段全景形状**与发版一致：`{STAGE:{status,startedAt,finishedAt}}`；胶囊链缺席 = 待执行。命令日志条目形状同发版（stage/cmd/exit/stdout/stderr/ms/source）。
- **路由**：`/restart`（菜单「**服务集重启**」挂服务管理区 order **25**（发版 20 之后; 2026-11-26 从「服务重启」order 45 改名重排——与单服务启停/`systemdRestart` 消歧义, 对齐拓扑术语「服务集」），`restart:view` 门控）+ `/restart/wizard`（hideInMenu）+ `/restart/tasks/:taskId`（详情不进菜单，activeMenu 回列表）。导航测试 `navigation.test.ts` 的全权限快照与 release:view 缺失用例已同步。
- **术语红线**（沿用发版）：用户可见词 = 重启单 / 重启单元 / 服务集重启；禁用 = 任务、job。
- **复用工具**：`utils/releaseWizard.ts` 的 `buildUnitBatches`（服务集×集群分批）、`utils/releaseDetail.ts` 的 `buildScopeSummary`、`utils/datetime.ts` 时间格式化。轮询本页内联（未复用 useReleasePolling——重启域 tick 间隔与终态集不同）。
- **滚动间隔文案走共享 helper（2026-11-29 修）**：`describeRollingInterval(seconds, '重启单元')`（`utils/releaseWizard.ts`）——语义 = **单元间永远并行，本参数只管单元内**（0 = 单元内并行；>0 = 单元内逐实例串行、上一实例终态后再等 N 秒）。历史上向导确认框与详情确认框各写一句、且把「单元内滚动」写成**「单元间等待」**（与实现相反，会让人算错整单耗时与爆炸半径）；两处文案已改走 helper 并加回归测试（`releaseWizard.test.ts`）。**新增同类文案一律走 helper，勿再手写。** ⚠️ **量词用「实例」不用「台/机器」**——一行 = 一个实例，一台机器可跑同一服务集的多个实例（同机多实例 = 多行，间隔逐实例各算一次），说「每台」会让人低估耗时。

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端契约：[`../backend/restart.md`](../backend/restart.md)
- 邻域：[`views-release.md`](views-release.md)（UI 母本）
