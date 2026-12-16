# 前端页面 — 任务中心与系统

> **代码位置**：`stonePlusWeb/src/views/task/` + `views/system/`
> **职责**：异步任务中心（列表 / 详情 / 子项命令记录）与系统信息页。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### 任务 `views/task/`

| 文件 | 作用 |
|---|---|
| `TaskListView.vue` | 任务分页 + 中文作业类型选择 + 状态筛选 + 进度条（success/total）；后端 opName 经 `operationLabel` 转业务文案，点详情跳 `TaskDetailView` |
| `TaskDetailView.vue` | 任务详情 + per-op 差异化子项分页表（账号检查类显示 IP/用户名/端口/结果摘要；主机采集类显示 IP/结果摘要/错误；**进程类 processStart/Stop/Restart + 批量 *Batch (2026-10-27) 显示纳管 ID 链接 + 结果（`processResultText` 按 resultData code/status 派生中文 — bind 三分 绑定成功/歧义/未命中 + START_*/STOP_* 变更码走 LAST_CHANGE_CODE_META）**；**进程类状态列 `processItemStatus` 从 resultData 派生业务结论 (2026-10-27): 终局失败 code → 失败 / 待确认 code (多候选/预匹配/停止后仍存活/追踪丢失) → 待确认 / 探活 status (ALIVE/REBIND/FAILED/DRIFT_MULTI) 与 bind 三分 / SKIPPED → 跳过 — success 位只是"SSH 执行是否成功", 不直接当业务结论展示**；**systemd 类 systemdStart/Stop/Restart/StatusSync 显示纳管 ID 链接 + 结果，V10**）+ 通用列（状态/耗时/开始时间/分类）+ 筛选栏（状态/IP关键字/失败分类，联动分页重置）；点「详情」打开 `ItemDetailDrawer`（账号/主机类）；**进程/systemd 类点「命令」打开命令记录弹窗（按 opName 分派 getProcessOpItem / getSystemdOpItem）**；非终态自动每 2s 轮询；**运行中遮罩 + 观察倒计时（**v4.1 2026-10-26**: OBSERVE_META 按 opName 映射 — processStop「正在停止进程并确认结果…」两阶段文案(终止→按弹窗选择观察, 估算 60s) + processStart「正在确认进程是否启动成功…」(50s) + processRestart「正在停止旧进程并启动新进程…」补终止阶段+中止提示(90s) + **批量 *Batch 四键 (2026-10-27, 文案沿用单条语义)**；估算覆盖优雅最坏值, 倒计时归零静默隐藏不显「超时」；PENDING/RUNNING 时显示中央大转圈 + 说明 + 估算倒计时，子项内容 blur 模糊化）**；主动作按状态显示「取消任务」「重试并创建新任务」；**批量任务结果分布 (2026-10-27): 4 个 *Batch op 的任务卡 stats 行下加派生 chips（item 按 processItemStatus 结论聚合 — 绑定成功/绑定歧义/未命中/跳过/失败…，≤100 条一次 size=100 拉全）**；**from 快捷返回：集中映射表 `FROM_TARGETS`（16 来源，含 process-batch 批量提交 → 返回服务列表）** |
| `ItemDetailDrawer.vue` | 子项详情抽屉（el-drawer 680px）：通用区（状态/分类/起止时间/耗时/错误）+ op 专属区（账号信息 或 主机信息 或 **进程信息（v2）**，ID 字段可点击跳转主机/账号详情页）+ resultData 递归扁平化渲染（嵌套对象展开 + `FIELD_LABELS` 中文标签映射，布尔值转是/否）+ 命令日志格式化（console 风格 pre）；打开时按 op 类型自动调 getCheckItem / getCollectItem / **getProcessOpItem** |

### 系统 `views/system/`

| 文件 | 作用 |
|---|---|
| `AboutView.vue` | 运行时信息（页面加载时间 + 显示时区 + 后端 java/os 段 via `/actuator/info`）+ `/actuator/health` 服务状态（运行正常 / db UP 等组件）；两卡并排均带刷新按钮；`/actuator/info` 已登录才返 java/os 技术栈指纹，未登录 silent 提示；「开发工具」面板的 API 文档按钮跳应用内 `/system/api-docs`（不再 `window.open` 外部页） |
| `ApiDocsView.vue` | 应用内嵌 swagger-ui（swagger-ui-dist 5.32 + SwaggerUIBundle spec 模式）— `get<T>()` 便捷方法拉 `/v3/api-docs`（自动带 Authorization 头 + 拦截器解包）→ spec 模式内存渲染；`requestInterceptor` 注入 Authorization 使 "Try it out" 与生产同源验真；路由 `/system/api-docs` 需 `system:apidocs` 权限点（v3：后端 `/v3/api-docs` 同样按此点鉴权） |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 异步任务与定时调度：[`task-schedule.md`](../backend/task-schedule.md)
- 前端通用组件：[`components.md`](components.md)
