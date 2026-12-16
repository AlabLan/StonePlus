# 前端通用组件 — `components/`

> **代码位置**：`stonePlusWeb/src/components/`
> **职责**：通用组件（`common/`）与业务组件（`business/`）。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `components/` — 通用 + 业务组件

### `components/common/`

| 文件 | 作用 |
|---|---|
| `PageHeader.vue` | 标准页头：title + 可选 subtitle + `actions` 插槽 |
| `StatusTag.vue` | 通用枚举 Tag：`<StatusTag :value="..." :meta-map="ENUM_META" />`，未匹配回退 info |
| `TaskStatusBadge.vue` | 任务状态专用 Tag：PENDING/RUNNING 加 loading 旋转图标，SUCCESS/PARTIAL 用对勾，FAILED/CANCELLED 用叉 |
| `EmptyState.vue` | `el-empty` 包装，props `description` 默认"暂无数据" |
| `TimeDisplay.vue` | 时间显示 **粒度阶梯 (2026-09-14 扩展, 全局共享组件)**: < 5min「刚刚」/ < 1h「X 分钟前」/ < 24h「X 小时前」/ **< 30d「X 天前」/ < 365d「X 个月前」/ 之后「X 年前」**；**唯一回退绝对时间的分支是「未来时刻」**（主机时钟漂移 — "时间在未来"本身就是诊断线索，显示相对反而掩盖异常）；el-tooltip 始终给完整绝对时间 + 当前时区（**精度不丢**，故长期历史可从"超 7 天跳绝对时间"改为持续相对 — 避免 `6 天前 → 2026-09-07 14:30:25` 的格式跳变，且列宽可控）；15s 自动刷新；**影响面 16 处调用**（各列表页时间列 + 详情页/登录日志/任务列表的时间字段） |
| `TimezonePicker.vue` | 顶栏时区下拉，写入 `useSettingsStore`；带 a11y 名称和窄屏宽度收缩 |
| `CheckStatsCard.vue` | 账号 SSH 检测当前快照统计（ECharts 环形 + 横向柱状）；接入 HomeView 工作台 + HostDetailView 账号 Tab；接受 `stats` / `loading` / `scope` props，subtitle 写"当前快照 · 全部纳管账号" |

### `components/business/`

| 文件 | 作用 |
|---|---|
| `HostFormDialog.vue` | 主机新建/编辑 dialog（IP 必填 + 正则校验 + SSH 端口 / 操作系统 / 描述；标签多选仅新建时显示，编辑时避免覆盖未知关联）；`v-model` 控制显隐，`@saved` 回调 |
| `AccountMultiSelectDrawer.vue` | 账号多选抽屉（定时调度 SPECIFY 模式专用）：候选区分页 + 关键字/类型过滤 + 勾选 + 跨页合并到右侧"已选"列；`v-model:selected-ids` 双向绑定；编辑模式入参 `selectedIds` 自动回显（拉全量账号过滤映射）|
| `HostMultiSelectDrawer.vue` | 主机多选抽屉（定时调度 SPECIFY + collectHostInfo 专用）：候选区分页 + 关键字/状态过滤 + 勾选 + 跨页合并到右侧"已选"列；走 `pageHosts` 候选集（UNVERIFIED+VERIFIED，排除 DISABLED — 与后端 ALL 语义 UNVERIFIED+FAILED 略有差异，DEMO 阶段够用）|
| `PasswordDialog.vue` | 账号明文密码展示 dialog（高敏）：账号 ID / 用户名 / 密码字段 + 复制按钮（`useClipboard`）+ 警告条；`v-model` 受控；AccountListView / AccountDetailView 复用 |
| `ImportTaskRows.vue` | 账号导入任务的行结果表（展开行内联）：行号/IP/用户名/类型/覆盖标记/状态/hostCreated/账号ID链接/错误信息 |
| `ProcessImportRows.vue` | **服务导入行结果表 (V21, 2026-10-10)**: 行号/IP/SSH用户名/服务名/入口模式(中文 tag)/状态(StatusTag 复用 IMPORT_ROW_STATUS_META)/「查看服务」链接(processId → /process/detail)/说明列 (errorMessage 红字优先 / warningMessage 琥珀兜底 — 失败与警告互斥展示) |
| `ProcessMultiSelectDrawer.vue` | 进程纳管多选抽屉（定时调度 SPECIFY 模式进程类 op 专用，v2）：候选区分页 + 关键字过滤 + 勾选 + 跨页合并右侧"已选"列；`v-model:selected-ids` 双向绑定 |
| `CommandInputField.vue` | 命令输入框 + 右下角放大编辑按钮（长命令友好；配 `ScriptEditDialog`） |
| `ScriptEditDialog.vue` | 脚本/命令放大编辑对话框（el-dialog 820px + 草稿恢复） |
| `TerminalText.vue` | 终端文本展示组件：默认单行截断省略号 + 点击弹窗看全值；**wrap 模式 (2026-09-04)**: 按容器宽度自动折行 (overflow-wrap:anywhere, 顺带解 el-descriptions 长命令行撑爆列宽), 不做 80 字符截断, 高亮/弹窗逻辑不变 — 详情页 6 处启用 (process 5 + systemd 1) |
| `TerminalText.test.ts` | wrap 契约: 默认截断/wrap 类/不截断/非 wrap 截断回退/高亮渲染 |
| `ScheduleFormFields.vue` | 调度表单字段抽取（name/opName/targetMode/cron/timezone/enabled）— ScheduleFormView 与 ScheduleDetailView 修改卡片复用；`step` prop (0=全部/1=名称/2=目标/3=cron) 支持新建页分步渲染；**目标范围 radio 由作业元数据 `targetModes` 动态渲染 + 每项 tooltip + 动态语义说明 + 「目标范围帮助」对话框**（模式定义/ALL 语义/op×模式矩阵（2026-11-20 起含「服务引用账号」列，仅 checkSsh 行 ✓），数据源 `OPERATION_GROUPS`）；cron 输入带"帮助"对话框（六段格式/字段允许值/常见示例/预览时区说明） |
| `PortsDialog.vue` | **监听端口展示弹窗**（v3 引入，**2026-09-01 复用**）：弹窗用 `portFormat.formatPortLabel` 渲染 `PortBinding(ip, port)` 列表（通配 `*` + IPv6 `[::1]` + 端口排序），含复制全部 / 跳 sshd 配置说明；2026-11-11 起调用方收敛为 `ListeningPortChips`（内置）+ `ProcessPatternEditor`（候选表格列，编辑器语境未收编） |
| `ListeningPortChips.vue` | **监听端口 chip 通用渲染 (2026-11-11 收编)**: 四处列表场景唯一实现 — 通用服务清单列 / 服务详情身份卡 / 台账实例表 (发布单元·服务集详情) / 批量加入移出页。三态: 非 ACTIVE(`state` 传入才判)→`-` / 未采集(null)+确认无监听([]) 合并「未知」(2026-11-10 口径) / 首个深色 mono chip + 蓝色「+N 更多」; 点击弹内置 PortsDialog (调用方不再自持 portsVisible/portsList)。**此前四页各自手抄发生漂移**: 台账域 plain 白底 tag、批量页空数组显示旧文案「无监听端口」、表头提示三样 — 口径变更只能改到作者想得到的几处, 新页面一律引用本组件 |
| `ProcessPatternEditor.vue` | 复用组件：特征列表增删改（v-model string[]）+ 实时测试（processId 为空禁用，提示先保存草稿）+ 候选表格（PID/PPID/USER/ps 工作目录/实际工作目录/**监听端口 — v3 三态: 未知/无监听端口/端口 tag, 仅展示不参与匹配**/START/CMDLINE）+ 父子关系提示（候选里 ppid 也在候选集 → 建议加特征绑定入口进程）+ **绑定按钮三态 (v3 强绑 2026-09-09: matchUnique 即候选=1 时显示, 任意状态可绑 — 原 isReady 按业务态收口的判定已随后端删字段; 新 prop `boundPid`=当前 mainPid, 命中同 PID → 置灰"当前已绑定此进程", 不同 → "改绑到此进程", 无绑定 → "绑定此进程"; 后端 confirm-bind noop 幂等兜竞态)** + matchUnique 时「保存特征」按钮（任意状态可更新特征元数据，不打断运行中进程）；**2026-09-01: 候选「完整命令行」列复用 `utils/highlight` 多特征多色高亮 + 长特征优先** |
| `AssignRolesDialog.vue` | **用户多角色分配对话框 (SPEC_PERMISSION_SYSTEM D10；v3: 全站唯一改角色入口 —— UpdateRoleDialog/主角色概念已随 user.role 删列退役)**: el-checkbox 全量替换语义 + 绑定用户已是 ADMIN 绑定时该选项置灰防误移除（后端 43_044 兜底）+ 保存走 `permApi.assignUserRoles` |
| `RoleTags.vue` (common) | **角色码 → 角色名 tags 通用展示 (v3)**: 空 → 「未绑定角色」；超出 max → 首个 +「等 N 个」弹层；顶栏 UserDropdownMenu / 个人中心 / 待审批 / 会话列表 / 用户列表共用 |
| `UserRolesCell.vue` | **用户列表角色单元格 (v3)**: RoleTags + hover 弹「继承后完整权限摘要」（GET `/admin/permission/effective?userId=`，模块级 Map 每用户缓存一次；含 via 链/零权限空态/错误 alert）+ 行内「查看实际权限」→ 跳权限仿真页 `?tab=effective&userId=` 预填反查 |
| `condition/` 组件群 | **ABAC 结构化条件编辑器 (SPEC_PERMISSION_SYSTEM D11, 2026-11; 禁自由文本 — 一切从 `/attributes/metadata` 构建)**: `ConditionEditor.vue`（对话框壳, 进出走 `utils/conditionTree` 的 normalizeTree）/ `ConditionNodeEditor.vue`（递归 COMPOSITE 节点: AND/OR 切换 + 增删 SIMPLE/COMPOSITE/FUNCTION 子节点）/ `ConditionSimpleEditor.vue`（按属性 dataType 过滤算子 + 按 uiComponent 选值控件: SELECT/NUMBER_INPUT/IP_INPUT/TIME_RANGE/DATE_RANGE/SWITCH, IN 算子逗号分隔数组值; 切属性自动 reconcile 算子与值域）/ `ConditionFunctionEditor.vue`（ipMatch 1 参/timeBetween·dateBetween 2 参, 参数提示来自 metadata signature）；保存链路: 编辑器 → normalizeTree → `GET /draft/lines` 全量重构（仅替换目标行 conditionJson, 其他行原文回带）→ `POST /draft/save` + expectedToken（43055 提示刷新）; **ruleExpr 由后端编译回填, 前端绝不自拼表达式** |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 前端页面 — 主机与终端：[`views-host-terminal.md`](views-host-terminal.md)
- 前端页面 — 任务中心与系统：[`views-task-system.md`](views-task-system.md)
