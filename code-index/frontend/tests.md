# 前端测试

> **代码位置**：`stonePlusWeb/src/test/` + `*.spec.ts`
> **职责**：Vitest 单元测试与 Playwright 端到端测试。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### 测试

| 文件 | 作用 |
|---|---|
| `vitest.config.ts` + `src/test/setup.ts` | Vitest + happy-dom 环境与清理；`coverage.include` 锁定 P0 改造的核心文件 |
| `src/router/navigation.test.ts` | 由 routes 派生的主菜单、active menu 和多级面包屑测试（**按 permissions 全集/子集构造，v3 无角色构造**；V10: 服务管理 children 含「systemd 服务」，order 介于通用服务与服务标签管理之间；**2026-10-16: 「文件管理」升为二级菜单组 — `section:files` 组 title 为「文件管理」、紧随远程终端 (order 5) 且位于资产管理 (order 10) 之前、组内 children 恰为 ['文件浏览','文件分发']**） |
| `src/router/guard.test.ts` | `decideRoute` 守卫纯函数：public 放行 / 未登录跳 /login / 待审批（status==='PENDING_APPROVAL'）锁 /pending / requiredPerm 拒绝 |
| `src/stores/auth.test.ts` | 鉴权 store：登录/登出/fetchMe/restore/setAuth/clearAuth/hasPermission + `whenReady` 就绪门 + localStorage 持久化 |
| `src/utils/request.test.ts` | axios 拦截器：`Result<T>` 解包 / 错误 reject `AppError` / X-Operator 头 / **403 喊出（v3）**：业务码 10003 或 HTTP 403 默认 ElMessage（后端文案优先 + fallback「暂时无法访问此功能，如需使用请联系管理员」；后端两版文案——roles 空=去审批/分配、非空=「当前角色暂未包含此功能, 如需使用请联系管理员开通」；`suppressForbiddenToast` 逃生门；useErrorHandler 对 10003 跳过防双弹；非 403 不误伤） |
| `src/utils/operationLabel.test.ts` | opName → 中文业务映射与未知值安全回退；`OPERATION_OPTIONS` 稳定清单（**含 changePassword**）；`OPERATION_GROUPS` 8 个可调度 op（**不含 changePassword** — 改密不可定时，D9）|
| `src/utils/passwordPolicy.test.ts` (2026-09-17) | 改密密码策略镜像契约：长度边界 (6-64) / 拒冒号 (chpasswd 行协议) / 拒控制字符（**注意尾部换行会先被 normalize 去掉从而撞长度下限 —— 与后端一致的顺序，不是漏判**）/ 三类字符缺失提示具体到类 (符号可选) / normalize 覆盖 U+3000·NBSP 且保留内部空白 |
| `src/constants/enums.test.ts` (2026-09-17, 2026-09-21 扩展) | 枚举完整性：`FAILURE_CATEGORY_ORDER` 与常量表逐项对齐+无重复（**该数组无类型约束，漏项 TS 不报错，只有本测试能盯住**）/ 每个分类与触发原因都有中文 label / `STATE_UNKNOWN` 三处齐备 / 改密触发原因与 `PASSWORD_CHANGE_AUTO` 是两个值 / 历史遗留大写值保持原样 / **三组 `*_BUCKETS` 的 key 序列逐字锁定 + 无重复 + 末位必是 `UNKNOWN`**（后端 `CASE WHEN` 字面量与前端 `string[]` 之间同样没有类型约束） |
| `src/utils/quartzCron.test.ts` | cron 解析 + 下次触发时间计算：6/7 字段、英文别名、step、OR 语义、跳过过去时间、step 秒级精度、错误检测、时区格式化 |
| `src/utils/stopConfirm.test.ts` | **2026-09-04 新增**: toObserveSeconds (观察→20 / 不观察→0 / 常量=20) + confirmStopWithObserve 弹窗契约 (默认 radio 载荷 observeSeconds=0 — **2026-10-26 默认档从不观察旧版 20 切到 0** / 标题·确认按钮透传 / 取消 confirmed=false) |
| `src/constants/processActionHelp.test.ts` | **v4 2026-10-26 新增**: 悬停文案关键词锁 (kill / 30 秒 / 自动改用 kill -9 / 20 秒 / kill -9 / 无收尾 / 停稳 / 中止) — **改后端默认宽限/观察秒数时本测试会红, 提醒同步前端数字** |
| `src/utils/processActionConfirm.test.ts` | **2026-09-14 新增**: 纯函数文案锁定 (pidSuffix: null/undefined/空串/纯空白 → 空串不拼 "(PID=null)"; stopStrategyText: 配了自定义停止命令展开原文 vs 默认策略; stopStrategyBrief 缩略; startCommandSummary: 未配置时「按匹配特征直接接管进程」) + confirmStopProcess 标题/按钮分派 (优雅「停止服务」+ 缺省按钮「停止」 vs force「强制停止」) + confirmStartProcess 缺省 `{confirmed:true, debug:false}` + confirmRestartProcess 标题/按钮分派 (v4: 「重启」/「强制重启」— 断言策略行含 kill -9 且不含「默认优雅停止」— vs toNormal「恢复正常启动」) + 三者取消路径 + `processProbeToast` 类型分派 (ALIVE/REBIND→success、FAILED/DRIFT_MULTI→warning、SKIPPED→info、未知→info 且回退状态原文) 与「探活: <短语> — <message>」文案。**注**: 弹窗 message 是内联组件 VNode, 文案由纯函数单测锁定, 此处不断言 VNode 内部文本 |
| `src/utils/systemdActionConfirm.test.ts` | **2026-09-14 新增**: `systemdActionMessage` 三动作文案锁定 (启动/停止「并回查确认」vs 重启「期间服务短暂中断」, 且 unit 名含 `@` 实例语法原样透传) + `confirmSystemdAction` 标题/按钮/弹窗类型分派 (启动「启动服务/启动」+info vs 停止「停止服务/停止」+warning vs 重启「重启服务/重启」+warning) + 取消 → false + `systemdProbeToast` 成功/失败类型分派 (失败 → warning + 原因, 无原因兜底「未知原因」; 非 false 一律 success) |
| `src/utils/permissions.test.ts` | **V13 文件管理**: permBits 剥类型位 / st_mode → 九宫格 / grid↔octal 往返稳定 / "0755" 4 位取后 3 位 / 非法输入 null / isValidOctal |
| `src/utils/capacity.test.ts` | **主机资产容量单位契约 (2026-09-21, 15 用例)**: 不足 1 GB/TB 不换单位 (512 MB / 310 GB) / 达到阈值换单位且整数不带小数尾巴 (1024 MB → `1 GB`, 1024 GB → `1 TB`) / **生产实测值逐条锁定** (64265→`62.8 GB`, 127989→`125 GB`, 385191→`376.2 GB`, 56325→`55 TB`, 112655→`110 TB`) / 上到 TB 档不越界 / null·undefined·NaN·负数 → `-` / **0 是合法值显示 `0 GB` 而非 `-`**。**2026-09-21 增 `describe('formatHostSpec')` 6 用例**: 三项齐全 `32 核 · 内存 62.8 GB · 磁盘 3.7 TB` / **内存与磁盘单位撞车时靠标签区分** (64G 内存 + 50G 盘 → `16 核 · 内存 62.8 GB · 磁盘 50 GB`, 小磁盘机器的真实困惑点) / **缺项跳过而非整列回退** (只采到部分的机器仍要有信息) / 三项全缺 (未采集) → `-` / CPU 为 0 或 NaN 不显示 (0 核不是合法规格) / 沿用底层换单位与无效值口径 |
| `src/utils/fileFormat.test.ts` | **V13 文件管理**: formatFileSize 进位 + null/负 → "—" / 文件名保留名与分隔符校验 / validator 返回 true 或具体文案 / **isDisplayDirectory (V13.4 PR-4: 普通目录按 directory 判定 / 软链按 permissions 串首字符 —— 指向目录的软链 `drwxr-xr-x` 判为目录, 纯链接 `lrwxrwxrwx` 判为文件) / parentPath + baseName (逐级取上级: `/a/b/c.txt`→`/a/b`, `/a`→`/`, 根仍返回根)** |
| `src/utils/codeLanguage.test.ts` | **V13.2 文件编辑器语法**: 扩展名提取 (Dockerfile/.gitignore 特例) / 运维配置映射 (yml/conf/sh/service/go) / **日志扩展名映射 (V13.4: .log/.out/.trace → log; 无扩展名的 /var/log/messages 与 syslog 刻意不做路径推断, 仍回退 plain)** / 未知扩展名回退 plain / auto 恒最前 + 每个 detect 结果有对应选项 / 覆盖记忆存取 + auto 清除 + 脏数据兜底 |
| `src/utils/editorDraft.test.ts` | **V13.4 编辑器工作副本**: key 组合 (同主机不同账号不串钥匙) + **key 不随 baselineMd5 漂移** (回归: 保存后用新 md5 生成 key 会删错草稿) + 读写往返 / 空内容 / 覆盖 / 未写过 → null + TTL 边界与过期即清 + 损坏载荷清坑 + 缺 baselineMd5 老载荷可读 + clear 幂等且不误伤同主机其它账号 + prune 只清过期前缀条目 (无关 key 不动) + localStorage 抛异常 (setItem/getItem/removeItem) 全程静默 |
| `src/utils/logMode.test.ts` | **V13.4 日志高亮 (23 条)**: 时间戳四形态 (ISO 含毫秒 / 逗号毫秒 / T 分隔 · nginx 方括号 · syslog 月日 · 纯时间) / 七个错误级都判 `invalid` + WARN 系 `string.special` + INFO 系 `className` + 六个调试级 `comment` / **小写普通词不染色 + ERRORS 不误伤 ERROR (边界)** / `[main]` 线程名 / IP:端口整体成段不被拆成四段 / 数字 · HTTP 方法 · 引号串 / **上下文行整行 comment (栈帧 · Caused by · ... N more), 且正文中间的 at 不触发整行判定** / **核心不变量: 每段拼回去与原行逐字相同** —— 一次覆盖"少消费 → 死循环"与"多消费 → 丢字符"两种失效模式 / 空行 / 可反复跑无残留状态 / **接线: `loadLanguageExtension('log')` 返回非 null (case 分支与动态 import 路径都通)** |
| `src/utils/editorSearch.test.ts` | **V13.4 查找纯逻辑**: buildSearchQuery (默认不区分大小写 / literal 恒 true + 文档里真 `\n` 字面量可命中 / replace 随 query 携带 / 缺省空串) + collectMatches (全量区间 / 大小写 / 正则 / 空查询与非法正则 → 空结果不抛错 / 截断标记 / **恰好等于上限不谎报 truncated** / limit<=0 / 空文档) + currentMatchIndex (命中下标 / 光标 → -1 / 不在命中上 → -1) + searchCountLabel (空查询 / 非法正则优先 / 无结果 / 未定位只报总数 / 截断带 +) |
| `src/utils/editorSearch.integration.test.ts` | **V13.4 查找装配 (真实 EditorView + happy-dom)**: `basicSetup + search()` 可共存挂载 / setSearchQuery 往返 / 有效查询下 replaceAll 真的替换且**不带出原生面板**; **核心一组是"库的陷阱"的证据** — 空查询与非法正则时 `replaceAll` 不会安静失败, 而是返回 true 并**打开 CodeMirror 原生 English 搜索面板** (`searchPanelOpen=true` + `.cm-panel` 出现), 同时断言组件里 `matchNavigable` 同口径判定为**不可用** (即 UI 确实堵住了); 对照: 有效查询 + 0 匹配是安全的 (返回 false, 不弹面板) — 库若改变此行为这组会失败, 即重新评估 matchNavigable 的信号 |
| `src/utils/diffChunks.test.ts` | **V13.4 对比窗口纯逻辑**: countLineDelta (无差异 0/0 / 纯插入只计新增 / 纯删除只计删除 / 替换两侧都计 / 多块累加 / 单行块) + chunkIndexAt (命中下标 / 含首含尾边界 / 块间 → -1 / 空列表) + hasImpreciseChunk (precise 缺省视为精确) + chunkLabel (无差异 / 第 x 共 N 处 / 位置未知只报总数) + deltaLabel (只有一侧时另一侧不出现 / 都为 0 → 空串) |
| `src/utils/errorMessage.test.ts` | 已知码 → 友好文案 + hint 换行合并；未知码走 message；全空走 fallback；null/undefined 安全；**preferMessage 例外**（文件码 message 优先 + hint 第二行 / 空 message 退回 friendly / 非文件码行为不变）+ **dynamicHint**（30111 目录"遍历"→ 提示条一键浏览措辞 / 文件 → 「更多」高权限预览编辑 / 空 message 退静态 hint） |
| `src/views/file/FileManagerPanel.sudo.test.ts` | **V13.5 sudo 高权限接线（V13.5.1 起无面板开关）**: NORMAL 三入口全置灰 + 菜单内原因 / 工具栏无开关残留 / 高权限编辑点击后每次 preview 都 elevated=true（不锁次数 — 双 watcher 首开连发是既有行为）/ 目录「高权限浏览」elevated=true 拉取 + 横幅出现 / **30_111 撞墙 → 就地提示条 → 点按钮 elevated=true 重拉 → 横幅出现提示条消失 → 「上级」可普通身份离开** / 会话内点文件名自动提权 + 退出后重拉不带 elevated；**mock 坑: `vi.clearAllMocks()` 不清 `mockImplementationOnce` 排队实现会跨用例泄漏, 用 `resetAllMocks`** |
| `src/utils/errors.test.ts` | `AppError` 构造字段；`isCancelError` 覆盖 `'cancel'`/`'close'`/Error/null/数字 |
| `src/composables/useErrorHandler.test.ts` | 默认 toast / silent 关闭 / silentCodes 命中关闭 / cancel 静默 / options 覆盖 defaults（不合并数组） |
| `src/composables/useTerminalSocket.test.ts` | WS 生命周期契约 (FakeWebSocket stub): buildTerminalWsUrl (http→ws / https→wss + query) / connecting→started→open / 数据帧回调 / UTF-8 中文输入不破坏 / 未连接输入丢弃 / error 帧转发 / resize 控制帧 / 服务端关闭→onClosed / 主动 close 不回调且幂等 / 旧连接消息不回放 |
| `src/utils/datetime.test.ts` | 时区格式 / 非法 ISO 拦截 / `toUtcIso` / `toUtcIsoFromDate` / `fromNow` 五项行为契约 + **`formatDuration` (2026-09-14): null·undefined·非法串 → `-` / 未来时刻 → 「刚刚」(不显示负数) / 59 秒 → 「小于 1 分钟」/ 分钟·小时·天三级进位 + 尾项为 0 省略** |
| `src/utils/navigationProgress.test.ts` | nprogress wrapper 的 inflight 计数 + start/end/reset 行为契约 |
| `src/utils/taskFromTargets.test.ts` | 任务详情返回来源映射：**13 来源** label/path、业务实体带 fromId、未登记回退（'返回'/null→router.back）、**topo 回程动态命名（发布单元/服务集详情/集群详情/兜底台账, 2026-11-10）** |
| `src/utils/highlight.test.ts` | **2026-09-01 新增**: escapeHtml / escapeRegExp / highlightPatterns 多特征多色 + 长特征优先 + 空 pattern 边界 |
| `src/utils/portFormat.test.ts` | **2026-09-01 新增**: formatPortLabel 通配简写（`0.0.0.0` / `::` → `*`）+ 具体 IPv6 加方括号 + summarizePorts 折叠阈值 |
| `src/utils/processPattern.test.ts` | **2026-09-22 新增 (v2)**: normalizeCwd (去尾 `/` 根目录保留 / 空白转 null) + matchesCwdPattern 前缀语义 (子目录命中 / 同级目录与子串路径不命中 / realCwd 缺失不命中) + highlightCwdMatch (命中前缀包 mark / 不命中原文转义) — 与后端 ProcessPatternSpecTest 锁定同一语义 |
| `src/views/HomeView.test.ts` | 工作台四块面板 + 各域 KPI 数字（含服务"待处理=READY+UNTRACKED"归类）+ 无最近执行记录 + 错误重试入口 + **主机面板 8 图的标题序列**（顺序即布局）+ **三张分桶图的 y 轴类别严格等于档位数组**（mock 刻意让数量最多的一档不在首位 ⇒ 一旦被改成按数量排序就会红）+ **临期分布饼图第四桶「疑似过期(快照陈旧)」灰色且与「已过期」异色、KPI「7天内临期」不含 stale（D9）** |
| `src/views/host/HostListView.test.ts` | 行操作列「详情 + 更多 ▾」行为契约（详情 link / dropdown trigger / 3 个菜单项 / divided / 采集 / 编辑 / 删除）；**2026-09-21 +2 用例**: 架构与发行版筛选拆成精确参数下发（`uos|20` → `osDistribution` + `osVersion`）/ 未选时不下发（空串不能变成 `arch=""`） |
| `src/views/host/HostLabelView.test.ts` | 行操作列「更多 ▾」行为契约（编辑 / 删除，删除走 ElMessageBox） |
| `src/views/account/AccountListView.test.ts` | 行操作列「详情 + 更多 ▾」行为契约（SSH 校验 / 查过期时间 / 删除）；**2026-11-10 导出账号 dropdown 三范围 (v3 口径)**: 无 `account:export` 权限点隐藏 / 有权限显示 / 菜单含失败/校验正常/全部 / 选范围→二次确认→调 `exportAccounts(scope, 'Asia/Shanghai')` + `downloadBlob`（文件名含 scope 片段）/ 取消不调接口（菜单弹层 teleport 到 body, 仿 row 菜单查找; auth store 直接置 permissions 模拟） |
| `src/views/process/ProcessImportView.test.ts` | **V21 服务导入 (2026-10-10, 7 用例)**: mount 拉任务列表 + 统计渲染（成功/跳过/失败 chip） / 展开行拉行结果 + 失败指引与成功 warning 文案渲染 / 「查看服务」跳 `/process/detail/:id` / 上传成功分型提示 + 刷新 + 返回 false 阻止 el-upload 默认请求 / 上传失败不刷新 / 模板下载走 axios blob / `ProcessImportRows` taskId 变化重载 |
| `src/views/account/ProfileView.test.ts` | 个人中心：基本信息 + 改密卡片渲染 / ADMIN 用户显示管理后台入口（非 ADMIN 隐藏）/ 改 profile 与改密码提交后跳 /login |
| `src/views/admin/UserListView.test.ts` | 用户管理：默认 tab=all 调 pageUsers、pending 路由调 listPending、表格列渲染（锁定/解锁交互复杂留 e2e） |
| `src/views/admin/SessionListView.test.ts` | 在线会话：mount 调 pageSessions、渲染用户名 / IP / masked token |
| `src/views/auth/LoginView.test.ts` | 登录页：渲染 / 注册链接跳 /register / 成功调 login+fetchMe 并跳转（含 next 参数）/ 失败不跳转由 useErrorHandler 弹 toast |
| `src/views/auth/RegisterView.test.ts` | 注册页：渲染 / 登录链接跳 /login / 合法表单调 register 并跳 /login |
| `src/views/auth/PendingApprovalView.test.ts` | 待审批页：标题 + 退出按钮 / mount 拉 getMe + 轮询发现 ACTIVE 跳 /、LOCKED 跳 /login |
| `src/views/process/ProcessPatternWizardView.test.ts` | **2026-09-22 新增 (v2)**: 特征匹配单页绑定按钮三态 (v2.2) — 唯一命中且 PID=当前 mainPid → 禁用「当前绑定的就是此进程」/ 唯一命中 PID 不同 (换绑) → 可点 / 未绑定 (mainPid=null) → 唯一命中即可绑定 |
| `src/components/business/HostFormDialog.test.ts` | 新建/编辑主机时标签行为、updateHost 调用载荷和 saved 事件 |
| `src/components/business/ApproveUserDialog.test.ts` | 审批对话框（v3）：角色多选（ADMIN 置灰禁选 + 空选=零权限 ACTIVE 提示）+ approve 调用载荷 + saved 事件 |
| `src/components/business/EditUserDialog.test.ts` | 编辑用户对话框：字段回显 + updateUser 调用载荷 |
| `src/components/business/ResetPasswordDialog.test.ts` | 重置密码：强度校验 + 二次一致 + 提交载荷 |
| `src/components/business/ScriptEditDialog.test.ts` | 脚本编辑对话框：草稿恢复 + 保存 |
| `src/components/business/UserTableActions.test.ts` | 行操作 dropdown：详情 + 更多 ▾ + 自杀类禁用（UpdateRoleDialog 及其测试已随 v3 随删除 —— 改角色统一走 AssignRolesDialog） |
| `src/components/business/ProcessPatternEditor.saveflow.test.ts` | 特征保存流（v2 三组特征保存 / 无特征草稿 / 保存前语义确认） |
| `src/components/business/FileUploadDrawer.test.ts` | **V13.3 上传前同名预检分流**（mock `@/api/file`；走 el-upload 的 `onChange` prop 注入文件 + 150ms 等过 120ms 聚合窗口）：无同名→合并成一次预检后直传且 `overwrite=false` / 有同名→弹窗且一字节不传 / 预检失败→降级直传 / 选跳过→不上传且行内给原因 / 选覆盖→带 `overwrite=true` / 取消本次→非同名文件也一并不传 / **同名项是目录时「全部覆盖」不会把它变成覆盖** |
| `src/components/common/CheckStatsCard.test.ts` | 快照统计卡片渲染（环形 + 柱状） |
| `src/components/common/TimeDisplay.test.ts` | 相对时间五档阶梯（刚刚 / 分钟 / 小时 / **天·30d 边界** / **月·30d 起算** / **年·365d 起算**）+ **未来时刻走绝对格式**（自定义 format + settings 时区）+ 无效值 `-` + 15s 刷新跨边界 + tooltip 开关 |
| `src/components/common/UserAvatar.test.ts` | 首字母 + HSL 哈希背景 |
| `src/components/common/UserDropdownMenu.test.ts` | 顶栏用户菜单（登录/登出/个人中心） |
| `playwright.config.ts` + `e2e/shell.spec.ts` | production `/app/` base 下的工作台、菜单、面包屑、详情动作和系统信息 smoke flow（**会话种子走 localStorage 直注 + `/auth/me` mock 带 roles[]/permissions[]，v3 守卫竞态修复路径被此覆盖**） |
| `e2e/auth.spec.ts` | 鉴权端到端（登录/失败/401/admin 菜单(6 项, 含角色与权限/权限仿真)/登出；mock 全带 roles[]/permissions[]） |
| `e2e/admin-user-mgmt.spec.ts` | admin 用户管理端到端（列表/待审/会话/审计/RoleTags 徽标） |
| `e2e/forbidden.spec.ts` (v3, 2026-11) | **403 要喊出来**：零权限用户加载受 403 的保护资源，断言请求层默认 toast 可见（后端文案优先）——防"点了没反应"观感回归 |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 前端页面 — 进程纳管与 systemd：[`views-process.md`](views-process.md)
- 前端状态与常量：[`state-constants.md`](state-constants.md)
