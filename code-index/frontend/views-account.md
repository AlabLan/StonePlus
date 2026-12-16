# 前端页面 — 账号、运维与调度

> **代码位置**：`stonePlusWeb/src/views/account/` + `views/operation/` + `views/scheduled-task/`
> **职责**：SSH 账号清单 / 详情、运维操作入口、用户自定义定时调度。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### 账号 `views/account/`

> **不变量：账号 SSH 校验状态展示四页统一（2026-11-20）**。账号清单 / 账号详情 / 临期账号 / 服务引用账号都用 `components/business/AccountCheckStatus.vue`：结构 = `StatusTag(CHECK_RESULT_META)` + `StatusTag(FAILURE_CATEGORY_META)` 两段式，失败分类一律中文（`AUTH_FAIL`→「密码错误」、`PASSWORD_EXPIRED`→「密码过期」），**不再显示英文原始枚举串**；无 `lastCheckTime` = 灰字「未校验」不伪装正常。**改口径只改这个组件，别改 enums.ts 定义**（全站任务详情/CheckStatsCard 也用这两个 META，改了会波及无关页）。单测 `AccountCheckStatus.test.ts` 锁口径。注意「服务引用账号」页的「风险等级」列是排序决策视图，读同字段但保留语义单标签，不属此统一范围。
>
> **不变量：快照「已过期」断言降级（2026-11-20, D9）**。`utils/accountRisk.ts` 的 `isSnapshotUnreliable(account)` = `lastExpireQueryFailed || isCredentialMismatch`（`AUTH_FAIL`）。临期页 / 服务引用页「密码过期时间」列在 `isExpired && isSnapshotUnreliable` 时把确定红「已过期」换成 warning「疑似过期(快照陈旧)」+ tooltip——因为账号被外部改密后旧密码查不到新过期时间，快照停在旧日期，到点会假报「已过期」。**边界**：`PASSWORD_EXPIRED` 是主机实测真实过期，不算不可信、不降级。**不动 `isExpired()` 和风险等级算法**（排序口径不变）。临期页已删独立「快照可信度」列，把待同步/查询失败内联进日期列。生产每日 `getExpireTime` 全量调度（V34 注释 `07:11`）让查询失败信号保鲜，无需定时根治。`accountRisk.test.ts` + 两页测试锁口径。

| 文件 | 作用 |
|---|---|
| `AccountListView.vue` | 账号分页表 + 筛选条（**B 方案 2026-09-21 下午**: 主行=关键字/类型/标签(带全部·任一), 最近校验+失败分类收进「更多筛选」popover(计数+清空+`teleported=false`), 与 HostListView 同模式, 布局样式在全局 `.filter-bar--advanced`；**最近校验（SUCCESS/FAILED/UNCHECKED）+ 失败分类（V7，联动：选分类自动锁定失败、最近校验离开失败清空分类）**）+ 标签列（labelIds → 全量标签 map 渲染 el-tag）；行操作列「**文件（V13, 跳 /files?hostId&accountId&scope=HOST, `hasPermission('file:view')`）** + 远程终端（`hasPermission('terminal:use')`）+ 详情 link + 更多 ▾」展开（SSH 登录校验 / 查过期时间 / 密码延期 — **提交后跳任务详情（from=account-list 可返回列表）** / **查看密码（`account:password:view` 权限点, ElMessageBox 二次确认后开 `PasswordDialog`）** / **修改密码（`account:password:change`, SPEC_CHANGE_PASSWORD E2 单台改密弹窗）** / 删除，删除走 ElMessageBox 二次确认）；**页头「导出账号」dropdown（2026-11-10 三范围收编, `account:export` 权限点可见, 与"查看密码"同为涉敏口径——v3 均挂预设角色 SENSITIVE_DATA）**: trigger=click 菜单三范围（失败账号 / 校验正常账号 / 全部账号）→ ElMessageBox 高敏警告二次确认（文案按范围: failed 保留旧密码回灌语境）→ axios blob 下载（scope+tz=settings 时区）→ success toast；文件名 `stone-plus-accounts-<scope>-<时间戳>.xlsx` |
| `AccountDetailView.vue` | 2 个 tab：基本信息（含最近 SSH账号登录校验结果+分类 + 密码过期时间 + 同步中标记 + **V6 标签展示**）/ 操作历史（按 LOGIN_CHECK / EXPIRE_QUERY / **RESET_EXPIRE** 切换分页 — 前两个走 `pageAccountHistory`，第三个走独立 `pageAccountResetExpiryHistory`，表格列按 `ResetExpiryLogVO` 差异化：执行账号 link + 策略 + 延期前/延期后 + never 标记）；顶部 3 张摘要卡（最近 SSH账号登录校验 / 最近 SSH账号过期时间查询 / **最近 SSH账号密码延期** — 第三张展示 before→after + strategy + executor）；页头主动作「**文件管理（V13, 跳 /files, `hasPermission('file:view')`）** + 「远程终端（`hasPermission('terminal:use')`）」+「SSH账号登录校验」+ **「查看密码」**（`account:password:view`, ElMessageBox 二次确认后开 `PasswordDialog`）+ 「更多」下拉（SSH账号过期时间查询 / SSH账号密码延期 / 编辑（**V6 标签多选回显**）/ 重置密码 / 删除走 ElMessageBox 二次确认）+ **「修改密码」(2026-09-17, SPEC_CHANGE_PASSWORD E3, `account:password:change` 权限点)**；**第 3 个 tab「改密历史」(2026-09-17)**：读 `pageAccountChangePasswordHistory`, 两个来源 (HOST_SSH / PLATFORM_STORED) 同表返回, 展示 时间/来源/结果+失败分类/证据 (`verified=true`→「指纹确认」, 判定成功但 `verified=false`→「弱证据」)/执行账号/操作人/说明；**独立 tab + 独立 ref** (不复用操作历史的 `historyType` 切换 —— 那三类表格列结构差异已很大), 切到该 tab 才拉数据 |
| `ChangePasswordWizardView.vue` (2026-09-17) | **批量改密三步向导**（SPEC_CHANGE_PASSWORD E1，路由 `/account/change-password`）：Step1 双栏选择（左侧 `pageAccounts` 候选 + 跨页勾选，右侧已选区 + 琥珀预检警示 + 规模软提示）/ Step2 统一密码或逐行密码（行内重掷）/ Step3 明文预览 + 导出 Excel + 知晓勾选；**快捷 chip 是"一次点清"而非"改筛选条件"**：点一下调 `resolveChangePasswordTargets({credentialStatus})` 拿全集 id → 按 `credentialParamsOf` 翻页（size 500）补齐展示字段后整体并入已选，chip 上的 (N) 来自 resolve 的 `totalCount`；深链 `?accountIds=`（E4）/ `?status=FAILED`（主清单引导，**必须在 `loadCandidates` 之前 apply，否则筛选器与列表对不上**）；生成密码按 `GENERATE_BATCH=400` 分批（后端单次上限 500，超出会静默少给）；提交后跳 `/task/:id?from=change-password` |
| `AccountCreateView.vue` | **三步引导向导**（归属方式引导卡二选一 → 账号信息 → 标签）：关联已有主机 / 通过 IP 快速录入（主机不存在时自动创建）；账号类型带"帮助"对话框（Root/Sudo 无密/Sudo 需密/普通 + 各自能力说明）；提交后跳详情 |
| `AccountImportView.vue` | 下载模板（原生 `<a download>`）+ 上传 Excel（`el-upload` + 自定义 axios）+ 任务列表 + 展开行结果 |
| `PasswordQueryView.vue` | 密码查询独立页面（侧栏菜单项 order=15，介于「账号清单」与「账号导入」之间）：IP + 可选 username 表单 + 三态 `MatchStatus` 结果区（`OK` 渲染 `el-table` + 复制按钮列；`USERNAME_NOT_FOUND` / `IP_HAS_NO_ACCOUNTS` 渲染 `EmptyState` 提示）；顶部警告条 |
| `ExpiringAccountView.vue` | 临期账号页面（侧栏菜单项 order=25）：N 天窗口选择（默认 7）→ 分页展示快过期 + 已过期账号 + 勾选后一键批量延期（走 `resetExpiryBatch` → 跳任务详情）；顶部快照数据提示 + 跳「SSH账号过期时间查询」入口；**状态 tag 按来源分列 (2026-11-11 初版单列弃用; 2026-11-20 D9 起两列)**：「密码过期时间」= 快照层（已过期/N 天后 + 日期 + **内联可信度注脚**：待同步 + `lastExpireQueryFailed`→「查询失败」；快照过期且 `isSnapshotUnreliable` 时红「已过期」降级为 warning「疑似过期(快照陈旧)」；原独立「快照可信度」列已删）/「最近 SSH 校验」= 主机实测层（**2026-11-20 起走共享组件 `AccountCheckStatus`，结果 danger「失败」+ 中文分类 warning「密码过期」/ danger「密码错误」两段式，与账号清单/详情页同口径，不再用旧的单标签「密码已过期」/「存密失效」，也不显示英文串**）；**两列独立不互相替代**——快照「N 天后」与实测失败并排 = 快照已过时的直接证据；列头问号 tooltip 即各列口径；**快照判定函数 `daysLeft`/`isExpired` 仍与「服务引用账号」页共用 `utils/accountRisk.ts`** |
| `ServiceReferencedAccountView.vue` (2026-11-20, SPEC_SERVICE_REFERENCED_ACCOUNTS) | 服务引用账号（侧栏 `services` 组 order=35 辅助区末位，2026-11-26 从 order=12 后移——交叉查询视图不楔进实体清单主线；更早 2026-11-20 从 `credentials` 组 order=26 调入 `services`；权限 `account:view`）：被服务引用账号的「存密有效性 × 爆炸半径」体检报告（只读 + 下钻 + 立即检测，非操作台）。页头「仅看有风险」开关（默认开）+「立即检测」（勾选行 → `checkSshBatch` → 跳 `/task/:id?from=account-service-refs`，诊断动作不改业务数据）；口径条 `el-alert` 说明数据基于 SSH 登录校验 + 过期查询快照 + 本页整体新鲜度，并展开 `orphanServices`（N 个服务引用了已删除账号，必然连不上）；筛选栏关键字（IP/主机名/用户名，后端无 keyword 参数故前端本地过滤）+ 与页头联动的风险开关；主表「风险等级」= **前端 `utils/accountRisk.ts` 六等级算法唯一排序键**（等级升序，同级按 `activeServiceCount` 降序；等级 6 被「只看有风险」过滤），另含 IP/主机名/用户名/类型/主机状态（**D3：DISABLED 主机下的被引用账号也展示**）、最近 SSH 校验（**共享组件 `AccountCheckStatus` 两段式，与清单/详情/临期页同口径**）、密码有效期快照（待同步/查询失败注脚）、引用服务（点 `active/total` 就地展开）、最近校验（未校验标灰）；展开行列出全部业务态服务（活跃排前、非活跃灰显、`accountDeleted`→「未知账号」），服务名跳 `/process/detail/:id?from=account-service-refs`；行操作详情跳 `/account/detail/:id?from=account-service-refs` + 更多▾（改密向导深链 `/op/change-password?accountIds=`、`resetExpirySingle` 延期）；分页完全沿用临期页模式 |

### 运维操作 `views/operation/`

> 三个 op 页面结构完全一致：三段式 radio (single / batch / all)，提交后跳 `TaskDetailView`。
> P0 已去掉「返回列表」按钮和操作内部术语，文案统一为业务视角。

| 文件 | 作用 |
|---|---|
| `CollectOpView.vue` | 主机信息采集：`collectHostInfoSingle/Batch/All`；单台可选指定执行账号 |
| `CheckOpView.vue` | SSH账号登录校验：`checkSshSingle/Batch/All` |
| `ExpireOpView.vue` | SSH账号过期时间查询：`getExpireTimeSingle/Batch/All` |
| `ResetExpiryOpView.vue` | SSH账号密码延期：`resetExpirySingle/Batch/All` |

### 定时调度 `views/scheduled-task/`

> 用户自定义 cron 定时执行已有 SSH ops（业务表为唯一真相源，后端 Quartz 闹钟 + 复用 task 链路）。
> 路由级权限点（`requiredPerm: 'schedule:view'`），与现有 ops 风格一致（v3：无角色口径）。

| 文件 | 作用 |
|---|---|
| `ScheduleListView.vue` | 调度分页表：名称 / 作业类型 / cron / 时区 / 目标模式 / 状态 / 创建者 / 下次触发；过滤（name / opName / enabled）；行操作「详情 + 更多▾」（立即触发 / 启用 / 停用 / 删除）|
| `ScheduleFormView.vue` | **三步引导向导**（基础信息 → 目标范围 → 触发计划，el-steps + 每步 validateField）：Step1 名称 + opName（取 `/scheduled-tasks/operations`，**`el-option-group` 按账号/主机/服务三类分组下拉**（数据源 `OPERATION_GROUPS`，每项带一句话描述，未知 op 兜底「其他」分组）；选中项下方展示描述）；Step2 targetMode（**由 `getOperationMeta(opName).targetModes` 动态渲染 radio** — 账号类 ALL/SPECIFY/LABEL、进程类仅 ALL/SPECIFY、resetExpiry 多 EXPIRING_WITHIN；每个 radio 带 `?` tooltip + 下方动态语义说明；**「目标范围帮助」对话框**（四种模式定义表 + 各类别 ALL 语义 + op×模式支持矩阵，当前作业高亮）；LABEL 按 op 类型加载账号/主机标签，SPECIFY 按 op 类型三选抽屉）；Step3 cron（5 个常用模板 + **实时 CronPreview** + **cron 帮助对话框**）/ timezone / enabled；字段由 `ScheduleFormFields` 的 `step` prop 分步渲染（编辑页复用同组件但单页） |
| `ScheduleDetailView.vue` | 详情集成编辑 + 执行历史：头部主动作（立即触发 / 启用/停用 / 修改 / 删除）；概览卡片（cron / 时区 / 创建者 / 创建-更新时间 / next-last fire，目标范围含 LABEL/EXPIRING_WITHIN 展示）；修改卡片（name / target（含 V6 LABEL 标签多选回显）/ cron / timezone，**cron input 实时 CronPreview**；仅 cron+timezone 变更触发后端 reschedule）；执行历史分页（按 `scheduled_task_id` 反查 task 表，含空集 SKIPPED 行）|


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 账号域（Controller / Service）：[`host-account.md`](../backend/host-account.md)
- 异步任务与定时调度：[`task-schedule.md`](../backend/task-schedule.md)
- 前端通用组件：[`components.md`](components.md)
