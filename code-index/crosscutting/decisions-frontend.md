# 前端设计决策 —「已知 / 重要的为什么」

> **代码位置**：`跨模块决策记录 · 前端`
> **职责**：前端关键设计的决策与原因对照表。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 已知 / 重要的"为什么"

| 决策 | 原因 | 详见 |
|---|---|---|
| Result 解包在拦截器 | 业务代码 `await get<T>(...)` 直接拿到 `T`，少一层 `.data.data` | `utils/request.ts` 注释 |
| **拦截器不自动 toast，业务用 `useErrorHandler`** | 错误统一抛 `AppError`，业务按上下文决定 silent / fallback / silentCodes 过滤；解决同一错误重复弹 toast、用户取消被静默吞、未知错误码透传三个问题 | `utils/request.ts` + `composables/useErrorHandler.ts` + commit `07e29bc` |
| 流式用 fetch 不用 axios | axios 拦截器会破坏 ReadableStream（`utils/stream.ts` 当前已无调用方，子项输出改为拉 item 详情 `commandLog` JSON 字段） | `utils/stream.ts` 注释 |
| 类型从 schema.d.ts 派生 | 避免后端改 VO 后前端 DTO 漂移 | `README.md` "已知 gap" + 根目录 `AGENTS.md` |
| 切换时区不发请求 | DB 存 UTC，渲染层只负责时区转换 | `stores/settings.ts` + `utils/datetime.ts` |
| 任务详情自动轮询 | 运维 op 全部走 async task 系统，避免 HTTP 阻塞；子项查询已下沉到 per-op item API | `views/task/TaskDetailView.vue` watch |
| **文件分发不接通用任务系统，前端只调 `/file-dist/*` (V22-V24, 2026-10-16)** | 通用 task 的 op 模型是"一个 op + 一批 target", 文件分发是"一份 Excel + 每行不同源/目标/策略" — 塞进 op 配置要么把 Excel 塞进 configJson (中途崩溃就丢意图) 要么加新 op 类型破坏通用性。故后端自有 `file_dist_task`/`file_dist_item` 双表 + 自带 mini worker, 前端配套**独立的 `useFileDistPolling` + 独立 api 模块 + 独立路由组**, 一个 `/tasks/*` 都不碰。代价是反压/恢复/统计都自己写一遍, 换来崩溃后行级续跑 | `api/fileDist.ts` + `composables/useFileDistPolling.ts` + `views/file-dist/` |
| **文件分发详情做成"一页流"而非多页跳转 (V22-V24)** | 草稿→预检→执行→行级结果是**同一条连续判断** —— 用户上传后要立刻看"哪几行错了、为什么错、要不要改 Excel 重传"。拆成"草稿页 / 预检页 / 执行页 / 结果页"会让人在页间来回跳, 每跳一次都要重新定位是哪一行出的问题。故详情页同时承载草稿态的预检/重传/执行按钮与运行态的实时进度与行级结果 | `views/file-dist/FileDistDetailView.vue` |
| **文件分发速度在前端算 (V22-V24)** | 后端回写进度有 2s/8MB **双阈值**节流 (慢链路 2s 心跳, 快链路自适应), 直接用相邻两次回写算速度会得到锯齿状跳变。前端按**两次轮询的字节差分 ÷ 时间差**算, 零后端成本; 无上轮样本或字节数未变则不估 (不显示 0 误导); 展示时标"估算" | `composables/useFileDistPolling.ts` `computeSpeeds` |
| **文件分发状态 chip 条按"关注优先序"而非字母序 (V22-V24)** | INVALID 排第一 (需要人处理: 改 Excel 重传), RUNNING 次之 (正在跑), 其余按结果排。字母序会把 INVALID 埋进中间, 用户扫一眼看不到"有几行要改" | `views/file-dist/FileDistDetailView.vue` `ROW_CHIP_META` |
| **文件分发的"取消"入口从前端撤下 (V22-V24, 2026-10-16)** | 后端取消是**协作式软停** —— 排队行真取消, 但在途行靠传输循环的逐块自查点退出 (活跃传输亚秒级停), **完全停顿的 socket 不响应 interrupt, 只能等 TCP 自行放弃**。"点了取消却还在跑"的观感比没有取消更糟 (用户会以为按钮坏了或反复点), 故 UI 不暴露, 端点保留仅供运维兜底直调。执行确认弹窗也明示"任务执行后不支持中途取消" | `api/fileDist.ts` `cancelFileDist` @deprecated + `views/file-dist/FileDistDetailView.vue` |
| **「文件管理」升为二级菜单组 (2026-10-16)** | 文件浏览 (V13) 与文件分发 (V22) 是同一域的两个能力, 平铺成两个一级菜单项会让侧栏被文件类占满; 归到一个「文件管理」组 (order 7, 紧随远程终端 5、在资产管理 10 之前) 既聚拢又不打散其他分组。⚠️ 菜单组类型是**字面量联合** (`MenuSection`), 加组必须同步 `router/meta.d.ts` 否则 TS 报错 | `router/routes.ts` + `router/navigation.ts` + `router/meta.d.ts` |
| **进程 stop/restart 二级化: 优雅·强制拆两档 (v4 2026-10-26)** | 强制停止/强制重启 (kill -9) 的破坏性与优雅档不同, 单入口会让用户不自知地跳过宽限; 二级拆开后破坏性由菜单名 + `PROCESS_ACTION_HELP` 悬停 + 确认弹窗三重表达。悬停文案数字对应 `stone-plus.process.*` 默认值 (宽限 25 秒/观察 20 秒), 测试锁关键词防文案漂移; 文案遵循「用户能懂」: 不用「拉起/升级/RestartSec」等内部词 | `processActionHelp.ts` + `processActionConfirm.confirmRestartProcess(force)` |
| **角色 v3 前端口径: 角色只展示, 权限才判定 (2026-11)** | 后端两层角色模型 (ADMIN 唯一超管通配 + 其余角色同层) 落地后, 前端所有 gate 一律 `hasPermission(点)`——`roles[]` 字段只用于徽标/展示 (RoleTags), 判定路径不读角色, 角色演进 (新增/改授权/换继承) 前端零改动。守卫的"待审批"判定看 `user.status==='PENDING_APPROVAL'` 而非权限空集 (语义精确, 与 GUEST 角色退役匹配); `restore()` 的 me 请求入 `readyPromise`, 守卫首次导航 `await whenReady()` 防竞态误判 403 (e2e 抓到的真实回归); 403 必须"喊出来" (请求层默认 toast + 后端文案优先)——静默 403 会被用户当成"点了没反应" | `stores/auth.ts` (`whenReady`) + `router/index.ts` (beforeEach async) + `utils/request.ts` (403 toast) + `constants/roles.ts` (仅展示投影) |
| X-Operator 头 = 当前登录用户 | 后端各业务接口的 operator/审计字段统一从 SecurityContext 取 (OperatorUtils)，前端 X-Operator 仅作预留/审计旁路 — 值经 `operatorResolver` 取登录用户名 | `utils/request.ts` `getOperator()` + 后端 `OperatorUtils` |
| dev base `/` vs prod base `/app/` | dev 用 vite proxy，prod 由后端 SPA fallback 兜底 | `router/index.ts` 注释 |
| RouterView 不用 `<Transition>` | 多根 SFC + Vue 3 Transition 会跳过子组件渲染；继续直接挂载 | `layouts/DefaultLayout.vue` 注释 |
| HostDetail 展示标签（V6 已解除"隐藏覆盖"封锁） | 早期 `HostDetailVO.labelIds` 未提供时前端不允许覆盖未知关系；V6 后端补字段后详情页直接展示 + 编辑回显 | `views/host/HostDetailView.vue` |
| 任务中心按 op 类别分支 | 任务中心对 op 按类别渲染（账号类/主机类/进程类/**systemd 类 V10**），新增 op 类别需在 `api/task.ts` 加函数 + `TaskDetailView` 加表格分支 + `ItemDetailDrawer` 加专属区（进程/systemd 类走命令弹窗而非抽屉）；同类内新增 op（如 resetExpiry）只需 `operationLabel` 加映射 | `views/task/TaskDetailView.vue` |
| 子项展示按 opName 差异化 | 不同 op 的 item 表结构不同（账号类有 username/port，采集类有 usedAccountId），表格列和详情抽屉按 op 分支渲染；新增 op 需在 `api/task.ts` 加函数 + `TaskDetailView` 加表格分支 + `ItemDetailDrawer` 加专属区 | `views/task/TaskDetailView.vue` + `views/task/ItemDetailDrawer.vue` |
| `toUtcIsoFromDate` 走 wall-clock 中转 | el-date-picker 选出的 `Date` 不能直接 `.toISOString().slice(0, 19)` 后调 `toUtcIso`，否则 dayjs 把它当 wall-clock 字符串再解释会引入 8h 偏移；专给 Date 用 `toUtcIsoFromDate(date, tz)` 走「Date → wall-clock → UTC ISO」 | `utils/datetime.ts` + `utils/datetime.test.ts` |
| 文件行「更多 ▾」永远可点、逐项置灰 (V13.4 PR-4) | 旧实现在 `!row.writable` 时**整块隐藏**菜单 —— 当时菜单里全是要写权限的动作, "藏起来"等价于"不可用". 加了复制之后这个前提不成立了: **复制只要求源可读**, 源可读但不可写时它本该可用, 隐藏式门控会让新功能天然不可用; 而且"入口消失"没法解释原因, 用户只会以为功能没做. 改为: 按钮恒可点 + 每项按自身需要的能力 `:disabled` (预览/复制 → readable; 编辑/移动/改名/权限/删除 → writable) + 菜单底部一行说明置灰原因. **原因不能挂在 tooltip 上**: `disabled` 的 `el-dropdown-item` 不派发鼠标事件, `el-tooltip` 挂不上去 (实测) | `views/file/FileManagerPanel.vue` |
| sudo 高权限: 开关改"列表身份", 权限置灰仍按登录账号 (V13.5) —— **⚠️ 本行交互描述已被下一行 V13.5.1 取代 (面板开关已删), 仅"权限判定口径"部分仍有效** | 高权限能解决两类完全不同的诉求 —— **"看不见"**(进不去 `/root` 那种 0700 目录) 与 **"动不了"**(看得见但 600 root 读不了). 前者只能靠列表以 root 执行, 后者靠单文件提权就够. 关键取舍: 一旦列表按 root 跑, 若把条目权限也按 root 重算 (后端 `effectiveTriple` isRoot → 7), 每行都变成可读可写 → 复制/移动/改名/删除/上传这些**没提权**的按钮就成了"看着能点、点了报权限不足". 所以约定: **列表与点名字打开吃开关 (根身份), 条目 readable/writable 永远按登录账号算**; 单文件提权另有「高权限预览 / 高权限编辑」两个**与预览/编辑并列**的菜单项 (只看账号类型置灰). 这样置灰不撒谎、也不需要"高权限模式下强行禁用其它菜单项"这种规则. 开关的 tooltip 挂在外层 `span` 上 (disabled 的 `el-switch` 同样不派发事件) | `views/file/FileManagerPanel.vue` + `api/file.ts` + `constants/enums.ts` `canElevate()` + 后端 `FileEntry` 判定口径 |
| **V13.5.1: 面板级开关移除, 改为"子树会话"式高权限浏览** | 用户实测反馈开关造成困惑 —— 开关是**模式类 UI**, 改变整个面板语境却与用户意图脱钩; sudo 的心智模型是"对这一下操作提权", 不是"进入 sudo 模式". 重构为: ① 工具栏开关删除; ② **反应式入口** — `loadList` 捕获 30_111 且 `sudoCapable` 时**不弹 toast**, 清空旧列表 (路径已变, 旧行会让"路径与内容"对不上) + 就地 `el-alert` 提示条「以 sudo 高权限浏览」一键重试; ③ **预知式入口** — 目录行「更多」→「高权限浏览」; ④ 会话绑定**进入时目录为根的子树** (`elevatedBrowseRoot`): 子树内点文件名自动 `elevated=true` 预览, `navigate()` 到子树外自动置 null 退出, 横幅常驻可手动退出; ⑤ 单文件「高权限预览 / 编辑」不变 (无状态按次提权). `30111` 的目录版 `dynamicHint` 同步改措辞 — 有 sudo 时 toast 根本不弹 (被就地提示条拦截), 提示文案必须对两种账号都成立 | `views/file/FileManagerPanel.vue` (`browseElevated` / `exitElevatedBrowse` / `isUnderElevatedRoot`) + `utils/errorMessage.ts` |
| **V13.5.2: 失败态可导航 + 面包屑易用性 + 全入口身份副标题** | ① 撞墙提示条把 `list` 置 null 后面包屑 (依赖 list 响应渲染) 整个消失 → 用户被困死在中转页, "不想提权就没法走"。`crumbs` 改为 `list` 缺失时**从 currentPath 逐级兜底拼接** (scopeRoot 取 `list.root ?? scopeInfo.root`), 失败态照样可点走人。② 面包屑易用性: **当前级改纯文本加粗不可点** (能点的是前级, 比全可点更易读)、`el-link underline="hover"` 悬停显下划线、新增「上级」按钮 (`Top` 图标, `canGoUp` 排除根与 scope 根 — 部署目录入口上去必然 30114)。③ 身份副标题 (`FileManagerView.contextSubtitle`) 原来在 PROCESS_DEPLOY 入口只显示"已锁定"不显示账号身份 → 改为所有入口统一 `以 SSH 账号 u @ ip 的身份浏览`, 部署目录入口追加"服务的部署目录（已锁定）" | `views/file/FileManagerPanel.vue` (`goUp` / `canGoUp` / `scopeRoot`) + `views/file/FileManagerView.vue` (`contextSubtitle`) |
| 行操作列「详情 link + 更多 ▾」 | 详情页 / 列表页行操作列统一模式 — 主操作 `el-button link` 居左，次要操作进 `el-dropdown`（更多 ▾ 文字按钮），危险动作 `divided` 分隔 + `ElMessageBox.confirm` 二次确认；列宽从 220-240 收到 100-150 | `views/host/HostListView.vue` + `views/account/AccountListView.vue` + `views/host/HostLabelView.vue` |
| **筛选条 B 方案（常用 + 更多筛选）** | 条件多的列表页 inline 流式排列必换行且换行点撞运气。统一模式：主行只留高频条件，低频条件收进「更多筛选」`el-popover`（按钮带已启用计数、面板内标签列定宽对齐、「清空高级筛选」清完即查），查询/重置按钮组 `margin-left:auto` 钉右端。**三个坑**：① popover 内容 teleport 到 body → 面板内下拉必须 `:teleported="false"`，否则点选项被判为 click-outside 面板自动关闭（date-picker/cascader 同理）；② `.filter-adv-*` 必须是**顶层全局类**（index.scss），嵌套在 `.filter-bar--advanced` 下够不到 teleport 内容；③ 布局样式扩散到 4 视图故提全局变体类 `filter-bar--advanced`（opt-in，不影响其他页的 `.filter-bar`），遵循 danger-action 样式"扩散应提全局"先例 | `styles/index.scss` + `views/host/HostListView.vue` + `views/process/ProcessListView.vue` + `views/systemd/SystemdListView.vue` + `views/account/AccountListView.vue` |
| 路由切换顶部进度条 | `beforeResolve` 触发 NProgress.start、`afterEach` 触发 end；inflight 计数避免 async 路由加载提前关闭；`onError` 兜底关条 | `router/index.ts` + `utils/navigationProgress.ts` |
| AboutView 用裸 axios + 手动拼 Authorization，ApiDocsView 用 `get<T>()` 便捷方法 | AboutView 的 `/actuator/info` 要静默处理 401（不触发全局跳 /login），裸 axios 不带拦截器 → 手动从 authStore 取 token 拼头；ApiDocsView 的 `/v3/api-docs` 需要拦截器解包拿纯 spec（原生 `http.get` 返回 AxiosResponse 包一层 data，会破坏 swagger-ui 渲染）→ 用便捷方法 | `views/system/AboutView.vue` + `views/system/ApiDocsView.vue` |
| 编辑器不再有「恢复草稿」入口 (V13.4) | V13 那套「输入即落草稿 → `draftAvailable=true` → 弹『检测到上次未保存的本地草稿』」让**用户自己刚敲的字把自己变成"上次的草稿"**; 更糟的是「恢复草稿」用最多晚 800ms 的快照**静默回塞编辑器**(不易察觉), 且保存后按**新 md5** 生成的 key 清理 → 删的是不存在的条目, 旧草稿永久残留、反复复活。改为: 打字全程零提示 (副本纯崩溃兜底) + 关窗一次确认 + 副本 key 与 md5 解耦 (删不可能删错) + 恢复动作留给后续的对比窗口 (显式、看得见)。**另一个必须记住的坑**: 关窗确认要走 el-dialog 的 `before-close`, 不能拦 `update:modelValue` — el-dialog 的可见性由**内部** `visible` 驱动 (`use-dialog.mjs` 的 `handleClose → hide`), 没给 before-close 时它已经把对话框关掉了, 事后拒绝只会变成"props 说开着 / 界面已关", 再点「在线编辑」也打不开 (modelValue 无变化, watcher 不触发) | `components/business/FileEditorDialog.vue` + `utils/editorDraft.ts` + `element-plus/es/components/dialog/src/use-dialog.mjs` |
| 日志高亮用自写 tokenizer + 借现成主题配色 (V13.4 PR-5) | 官方与社区都没有现成的日志语言包, 而日志天然**逐行自包含** —— 正是 `StreamLanguage` 的适用场景, 自写 60 行比引任何包都轻。**配色刻意"借" `defaultHighlightStyle`**: `token()` 只返回 tag 名 (`invalid` 红 / `string.special` 橙 / `className` 蓝 / `comment` 棕 / `meta` 灰 …), 颜色交给编辑器主题解释。三个理由: ① 与编辑器里其它语言同一套观感; ② **不必引入 `@lezer/highlight`** —— 实测它既不在 package.json 也不在根 node_modules, 而 `@codemirror/language` 不 re-export `tags`, 所以"自己定义色号"必然要加依赖; ③ 想改色只需改 token 名。**两个刻意的取舍**: 级别**大小写敏感** (不敏感会把日志正文里的 info / error 普通词也染色); 上下文行在**行首一次性消费整行**来近似"整行淡色" —— 真正的整行背景是 `Decoration.line` 的活, 要做到那步得再挂一个 ViewPlugin (超出本轮范围) | `utils/logMode.ts` + `utils/codeLanguageLoader.ts` + `utils/codeLanguage.ts` |
| 查找条自绘, 但命中高亮仍走 `@codemirror/search` (V13.4 PR-3) | 原生面板样式与 Element Plus 不统一、无中文文案 → 自绘查找条 (输入框 + 计数 + 上一下一个 + 替换两行)。但**底下的 SearchQuery 高亮照用** (正则/大小写/视口内装饰由库保证), 只是**导航与计数自绘**。三条必须记住的: **① 库在"查询无效"时会改去开原生面板** — searchCommand 包装器是 `state && state.query.spec.valid ? f(view, state) : openSearchPanel(view)`, 所以空查询/非法正则下调 findNext / replaceAll 会**冒出英文面板** (已在 `editorSearch.integration.test.ts` 里实证并锁住), 组件用 `matchNavigable` (valid && 有命中) 把这条路径在 UI 层堵死; **② Ctrl+F 必须在捕获阶段拦** — basicSetup 的 searchKeymap 把 Mod-f 绑给了 openSearchPanel, 而 CM 的键盘处理挂在编辑器内部 contentDOM 上, 在 el-dialog 上 `@keydown.capture` + `stopPropagation` 才能让它收不到 (顺带解决焦点在查找框里按 Ctrl+F 会弹**浏览器**查找框); **③ 高亮配色覆盖不需要 `!important`** — 库规则是 `.cm-<baseThemeID> .cm-searchMatch` (两个 class), scoped `:deep` 展开成 `.editor-cm[data-v-x] .cm-searchMatch` (三档), 特异性足够。另: 查找条打开时把 el-dialog 的 `close-on-press-escape` 关掉, 否则在输入框按 ESC 会连对话框一起关 | `components/business/FileEditorDialog.vue` + `utils/editorSearch.ts` |
| 「对比」用 MergeView 并排而不是自绘 diff (V13.4 PR-2) | 要的就是 IDEA/VSCode 那种并排对比 + 差异导航 + 单块回退, `@codemirror/merge` 恰好是这套 (自己写 Myers + 行装饰是重复造轮子且难稳)。三个必须记住的坑: **① 方向** — `revertControls: 'a-to-b'` 才是"把左侧内容写进右侧" (内部 `revertToA = revertControls === 'b-to-a'`, 取反), 自定义 `renderRevertControl` 只管长相, 包自己会打 `data-chunk` 并设 `style.top`; **② 时序** — 差异块**异步**就绪 (`measure()` 里 dispatch `setChunks` effect), 构造完立刻 `getChunks()` 拿到的是空数组, 且那次 update 既非 docChanged 也非 selectionSet → **不会**触发 updateListener, 必须自己延迟重读一次; **③ 只读** — 两侧 `editable: false` 不影响撤销箭头 (那是程序化 dispatch), 但**别**加 `EditorState.readOnly` (状态层只读可能连程序化写入一起挡掉); 另: 容器 `.cm-mergeView` 必须自己给高度 + `overflow: auto` (包不带样式) | `components/business/FileDiffDialog.vue` + `utils/diffChunks.ts` |

---

**更新原则**：新增/迁移/删除文件时，在对应章节补 / 删一行描述，并更新 [`structure-router.md`](../frontend/structure-router.md) 目录结构总览（如有变动）。
**不要**在这里写实现细节 — 那是源码注释 / `README.md` 的职责。


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端设计决策（框架与平台）：[`decisions-core.md`](decisions-core.md)
- 前端状态与常量：[`state-constants.md`](../frontend/state-constants.md)
- 前端 API 客户端：[`api.md`](../frontend/api.md)
- 前端页面 — 进程纳管与 systemd：[`views-process.md`](../frontend/views-process.md)
