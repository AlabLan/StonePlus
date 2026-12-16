# 前端目录结构与路由 — 目录总览 + `router/` + `layouts/` + `main.ts`

> **代码位置**：`stonePlusWeb/src/`（根）+ `router/` + `layouts/`
> **职责**：前端目录总览、路由表与守卫、布局、入口装配。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 目录结构总览

```
stonePlusWeb/
├── vite.config.ts                    # 构建配置 + dev proxy /api + /actuator + /system/features → :8080 + optimizeDeps.include (⚠️ legacy-modes 只能逐条列, 不能写 glob — 见决策表；⚠️ proxy 键按 startsWith 匹配, /system/features 必须写全路径 — 写 /system 前缀会把前端路由 /systemd/* 一并代理到后端, 直接输 URL/刷新 systemd 页拿到 401 JSON, 2026-11-14 实测修复)
├── package.json                      # 依赖 + dev/build/type-check/lint/test/verify 脚本
├── vitest.config.ts                  # 单元/组件测试 + P0 改造范围覆盖率阈值
├── playwright.config.ts              # `/app/` 生产 base 的浏览器 E2E 配置
├── e2e/                              # E2E 测试（playwright）+ verify.mjs（本地烟雾验证，不入 git）
│   ├── shell.spec.ts                 # 既有: 工作台 + 菜单 + 面包屑 smoke
│   ├── auth.spec.ts                  # 鉴权端到端 (登录/失败/401/admin 菜单/登出)
│   └── admin-user-mgmt.spec.ts       # admin 用户管理 (用户列表/待审/会话/审计/ProfileView ADMIN 入口)
├── index.html                        # 单页入口
├── .env.{development,production}     # VITE_API_PROXY_TARGET / VITE_API_BASE_URL
├── scripts/                          # copy-frontend.sh（DEPRECATED 2026-09-08, fatjar 由 Maven prepare-package 驱动）+ **gen-api.mjs（2026-11: gen:api 带鉴权重生成 schema.d.ts, 用法/原因见 [`api.md`](api.md)）**
└── src/
    ├── main.ts                       # Vue 应用启动 + Pinia/Router/Element Plus/zhCn/全局图标 + 鉴权注入 (setAuthTokenGetter/setAuthCleaner/setOperatorResolver/setRouterGetter)
    ├── App.vue                       # 根组件（<RouterView/> + onMounted authStore.restore()）
    ├── api/                          # axios 封装 + 各域 API 函数 + 自动生成 schema
    │   ├── index.ts                  #   - 集中 re-export
    │   ├── schema.d.ts               #   - openapi-typescript 生成（后端改 VO 后跑 gen:api; V6 标签字段为手写补丁, gen:api 后覆盖）
    │   ├── host.ts / hostLabel.ts / accountLabel.ts / account.ts / task.ts / import.ts / auth.ts / admin.ts / process.ts / processLabel.ts / systemd.ts / schedule.ts / workbench.ts / **system.ts** (特性探测, 无鉴权) / **file.ts** (文件管理 V13) / **permission.ts** (SPEC_PERMISSION_SYSTEM: 目录/角色授权/草稿/发布/快照/仿真/属性元数据; ConditionNode 手写, 见 [`api.md`](api.md))
    ├── components/
    │   ├── common/                   # 通用组件
    │   │   ├── PageHeader / StatusTag / TaskStatusBadge / EmptyState / TimeDisplay / TimezonePicker / CheckStatsCard
    │   │   ├── CronPreview.vue       # cron 表达式实时预览（输入即计算未来 5 次触发时间，按用户时区格式化；解析失败红字提示）
    │   │   ├── UserAvatar.vue        # 用户名首字母 + HSL 哈希背景圆
    │   │   └── UserDropdownMenu.vue  # 顶栏用户菜单（未登录: 登录/注册; 已登录: 头像+用户名+角色+个人中心+登出）
    │   └── business/                 # 业务组件
    │   │   ├── HostFormDialog / PasswordDialog / ImportTaskRows / **ChangePasswordDialog (单台改密弹窗, SPEC_CHANGE_PASSWORD E2/E3; 明文可见输入 + 后端生成 + 二次确认)**
    │   │   ├── AccountMultiSelectDrawer / HostMultiSelectDrawer / ProcessMultiSelectDrawer # 定时调度 SPECIFY 模式专用的"候选 + 已选"双栏多选抽屉（搜索 + 分页 + 跨页勾选 + V6 标签过滤）
    │   │   ├── EditUserDialog.vue    # 编辑 username/email/phone/status
    │   │   ├── AssignRolesDialog.vue # 用户-角色多选绑定 (角色 v3 唯一改角色入口; UpdateRoleDialog 已删; 自身已绑 ADMIN 时置灰防移除, 后端 43_044 兜底)
    │   │   ├── UserRolesCell.vue     # 用户列表角色单元格: RoleTags + hover 弹继承后完整权限摘要 (GET /admin/permission/effective, 模块级每用户缓存一次) + 「查看实际权限」跳仿真反查预填
    │   │   ├── ResetPasswordDialog.vue # admin 重置密码 (强度 + 二次一致)
    │   │   ├── ApproveUserDialog.vue # 审批 PENDING → ACTIVE + 角色多选 (v3: 从 /admin/permission/roles 拉, ADMIN 置灰禁选, 空选=零权限 ACTIVE)
    │   │   ├── UserTableActions.vue  # 行操作 dropdown (详情 + 更多 ▾; 自杀类禁用)
    │   │   ├── CommandInputField.vue / ScriptEditDialog.vue # 命令输入 + 放大编辑对话框（长命令友好）
    │   │   ├── TerminalText.vue      # 终端文本展示（点击查看完整内容）
    │   │   ├── ScheduleFormFields.vue # 调度表单字段抽取（ScheduleFormView / ScheduleDetailView 复用）
    │   │   ├── FileEditorDialog.vue  # 文件预览/编辑对话框 (**V13.4 草稿模型重构**: 打字零提示 + 静默本地工作副本 (`utils/editorDraft`) + 关窗一次确认「继续编辑 / 关闭并丢弃变化」(走 el-dialog `before-close`), 不再有「恢复草稿」; **V13.4 PR-2: footer「对比」与「保存」同级 + 冲突面板加「和远端最新版本对比」入口, 结果经唯一程序化写入口 `applyContentToEditor` 回填**; **V13.4 PR-3: 自绘查找条 (Ctrl+F / 底部「查找」入口; 编辑模式含替换、只读预览只查不改; 导航与计数自绘, 命中高亮复用 `search()` + `setSearchQuery`; `matchNavigable` 堵住"查询无效 → 库转去 openSearchPanel"这条陷阱)**; **V13.4 PR-5: 默认尺寸放大 (`min(1200px, 90vw)` + 编辑器 `clamp(360px, 60vh, 880px)`) + header 右侧「最大化 / 还原」(el-dialog 原生 `fullscreen`, 偏好记 localStorage; **V13.5.2 全屏高度改弹性填充** — `:deep(.el-dialog.is-fullscreen)` flex column 逐级下放, `.editor-cm` `flex:1` 精确填满 header/footer 之间, 替换旧 `calc(100vh - 340px)` 魔法数 (警告条显隐/查找条开合会让预算估错 → 编辑器上下空白), 切换尺寸后 350ms 补一次 `view.requestMeasure()`)**; **V13.5: `elevated` prop 高权限打开 — 标题挂「高权限」+ 顶部 ⚠️ 警告条 (warning 非 error, ❌ 会被当报错; 标题用终端类比 **sudo less / sudo vi** 让运维秒懂), 三条请求 preview/save/覆盖确认全透传 elevated**; 30_118 冲突三出路 + 按探测编码回写; V13.2 CodeMirror 6 语法高亮: 按扩展名自动识别 + 下拉手动指定 (手动选择按扩展名记忆 localStorage), 语言包动态 import; `loadedLang` 用 **shallowRef** — `ref<Extension>` 会触发 TS2589 递归爆炸)
    │   │   ├── FileDiffDialog.vue    # **差异对比窗口 (V13.4 PR-2)**: MergeView 并排 (左=参照版本只读 / 右=我的修改) + 「上一处/下一处」+ 「第 x / 共 N 处」+ 增删行数 + 未改动区域折叠 + 差异块中间的「←」= 采用左侧版本 (revertControls `a-to-b`); 打开即自动定位第一处; 关闭时若右侧变了才经 `apply` 交回编辑器 (不直接碰编辑器实例); 差异块异步就绪要点见组件头注释
    │   │   ├── FileTailDialog.vue  # **大日志末尾快照 (V13.6, PROPOSAL_FILE_TAIL §9 融合版一期)**: 只读 CodeMirror + 语言默认强制 'log' 高亮 (会话内可切) + 打开即拉尾窗 + **自动滚到底** + 手动刷新 (一次点击一次请求, 无轮询); 状态条: 编码 / 大小 / truncated "仅显示末尾" / partialLine "最后一行未写完, 刷新补全"; 无编辑语义 (无草稿/冲突/保存) — 与 FileEditorDialog 刻意分离 (那边是 CAS 编辑语义, 这边是流语义); **入口: PreviewModeDialog 选择对话框 (2026-10-28 重构, 替代初版 ElMessageBox 单行文案)**; offset/cursor 契约为二期增量跟进预留; 测试注意: modelValue 的 watch 非 immediate (先 false 再 setProps(true)), el-dialog 内容 teleport 到 body (断言走 document.querySelector, 单次 flushPromises 停在编辑器构建前)
    │   │   ├── PreviewModeDialog.vue  # **预览方式选择对话框 (V13.6, 2026-10-28)**: 两张可点卡片 (查看开头 head / 查看末尾 tail) + 文件上下文行 (name·size, 列表条目现成) + 高权限提示行; **尺寸感知推荐: size > 5MB (previewLimitBytes prop, 镜像 max-preview-bytes 默认) → 末尾卡「大文件推荐」徽标+描边; ≤5MB 两卡平权无徽标**; **回车跟随推荐** (window keydown preventDefault — 防聚焦卡片 Enter 原生 click 双发), Esc = 取消不发请求; 选择只 emit `choose('head'|'tail')`, 分流动作在父组件 (head→FileEditorDialog / tail→FileTailDialog, elevated 沿用); 文案限制 (5MB/256KB) 由代码兜底, 组件只陈述事实
    │   │   ├── FileChmodDialog.vue   # 权限九宫格 + 8 进制输入双向绑定 (V13; chown 不做, 提示走终端)
    │   │   ├── FileUploadDrawer.vue  # 上传抽屉 (V13; **V13.3 三段式: 聚合预检 (只发文件名) → 冲突决策 → 传输**; 多文件 FIFO 3 并发 + 每文件状态/真实进度 + 失败重试 + 兜底同名覆盖按钮 + 整批终态必有一条汇总提示, 全失败/全跳过也有弹窗)
    │   │   ├── FileMoveCopyDialog.vue # **复制 / 移动的目标选择器 (V13.4 PR-4)**: 目录导航 (上一级 + 面包屑 + 点目录进入 + 可直接输入/粘贴绝对路径) + 目标名称 (默认原名) + 同名预检 (复用 `POST /files/upload-precheck`, **零新增端点**) → 冲突时给「覆盖已存在的同名文件」勾选; **三条前端提前拦下的无效动作**: 目标落在源目录内部 (cp 会一路复制自己直到写满磁盘) / 目标与源完全重合 / 目标已有同名目录 (无法覆盖, 因为 cp/mv 会把它当容器塞进去); 预检是**优化不是门槛** (失败/超时一律放行, 由提交时的服务端判定兜底)
    │   │   ├── UploadConflictDialog.vue # **上传同名冲突决策弹窗 (V13.3)**: 同名清单 (远端大小/修改时间) + 逐项「覆盖/跳过」+ 一键全部覆盖/跳过 + 取消本次上传; **默认全部跳过** (覆盖必须是显式动作); 同名项是目录时禁用「覆盖」
    │   │   ├── FileDeleteConfirmDialog.vue # 两阶段删除 (V13; 待删清单缩进展示 + 超 1000 项升级确认词「删除N项」+ 失败按原因分组)
    │   │   └── policy-view/          # **策略检视组件族 (Policy Inspector PV1-7, 2026-11-04)**: CasbinPolicyView 渲染内核(纯只读无 emit; 生效/草稿/差异口径 × 结构/文本双视图) + PolicySection **模型驱动表格**(列=后端 model.policyTokens 派生, token mono 主表头; token 字面量只许出现在 policyColumns/policyRenderers 两处注册表 — 模型演进自动跟随) + GSection(快照口径 g===null 空态+叠加参考) + ModelLegend + ConditionNodeText(只读递归, 不引编辑器族) + policyText(按 token 序拼 casbin 文本, 页脚"不可回导")
    ├── composables/useTaskPolling.ts # 任务轮询 hook
    ├── composables/useTerminalSocket.ts # 远程终端 WS 封装 (buildTerminalWsUrl 纯函数 + open/send/resize/close 生命周期)
    ├── composables/useErrorHandler.ts # 统一错误处理: silent / silentCodes / 用户取消区分
    ├── composables/useClipboard.ts # 写入剪贴板 + ElMessage 提示
    ├── constants/                    # api 路径表 / 枚举 meta / 时区列表
    ├── directives/                   # **v-permission 指令 (SPEC_PERMISSION_SYSTEM §6)**: 挂载时无权限点即移除元素, `all`(默认) / `any` 模式; main.ts 全局注册; 是 UI 隐藏不是安全边界 (拦截在后端 AOP)
    ├── layouts/DefaultLayout.vue     # 侧边栏 + 顶栏 + 面包屑 + RouterView; 顶栏 header-right 加 <UserDropdownMenu />; 菜单按 auth.permissions 动态过滤
    ├── router/                       # routes + navigation + meta + guard
    │   ├── index.ts                  #   - createWebHistory + beforeEach 守卫 (decideRoute) + 进度条
    │   ├── routes.ts                 #   - RouteMeta 唯一事实源 (含 /login /register /pending 顶级 + account/profile + admin/* 权限组)
    │   ├── navigation.ts             #   - 派生主/辅助菜单、active item、多级面包屑; `hasMenuAccess(requiredPerm, permissions)` 按权限点过滤
    │   ├── meta.d.ts                 #   - RouteMeta 强类型声明 (public / **requiredPerm 单编码** / hideInMenu; MenuSection 字面量联合加组必须同步此处)
    │   └── guard.ts                  #   - decideRoute(to, AuthGuardState{isAuthenticated,isPendingApproval,hasPermission}) 纯函数: public 放行 / 未登录跳 /login / 待审批(status==='PENDING_APPROVAL') 锁 /pending / requiredPerm 不满足拒绝; **SPEC_PERMISSION_SYSTEM §6: requiredRoles 已废, 无角色特判**
    ├── stores/auth.ts                # Pinia 鉴权 store — 状态语义与 hasPermission 契约见 [`state-constants.md`](state-constants.md) (唯一正文处, 防双写)
    ├── stores/settings.ts            # Pinia 时区 store（localStorage 持久化）
    ├── styles/                       # tokens.scss + index.scss
    ├── test/setup.ts                 # happy-dom 初始化与清理
    ├── types/api.ts                  # Result<T> / PageResult<T> / PageQuery
    ├── types/swagger-ui-dist.d.ts    # swagger-ui-dist 最小类型声明 (npm 包无自带 .d.ts)
    ├── utils/                        # request / datetime / navigationProgress / stream / operationLabel / quartzCron / download / errors / errorMessage / editorDraft (V13.4 编辑器本地工作副本) / diffChunks (V13.4 对比窗口纯逻辑) / editorSearch (V13.4 查找纯逻辑) / logMode (V13.4 日志行式高亮) / capacity (主机内存·磁盘容量自动换单位: MB→GB→TB / GB→TB)
    └── views/                        # 页面（按子域分子目录）
        ├── HomeView.vue              # 运维工作台: 顶部快捷操作 + 四块纵向面板 (主机/SSH账号/服务/任务), 每块 KPI×4 + ECharts 图表; 数据源单一接口 /workbench/overview (五域); **主机资产面板 8 图 (2026-09-21: 第一行 状态分布·近7天新增·厂商归属·发行版/版本, 第二行 CPU架构·CPU核数·内存规格·磁盘容量; 后 6 张全部来自 collectHostInfo 采集字段, 三张分桶图按档位数组顺序渲染)**; 服务面板含 process 3 图 + **systemd 概要条 (V10, systemdTotal>0 时显示: 运行中/已停止/追踪丢失/失败 + 查看入口)**; 无"最近执行记录"; **账号「临期分布」饼图 2026-11-20 起四桶 (D9)**: 已过期(红) / **疑似过期(快照陈旧)(灰=待核实)** / 7天内(橙) / 7~30天(绿), 第四桶来自后端 `stale`, 与列表页降级同口径
        ├── NotFoundView.vue          # 404
        ├── host/                     # HostListView / HostDetailView / HostLabelView
        ├── account/                  # AccountListView / AccountDetailView / AccountCreateView / AccountImportView / PasswordQueryView / ExpiringAccountView / AccountLabelView / **ChangePasswordWizardView (批量改密三步向导, E1)** + ProfileView (个人中心)
        ├── operation/                # CollectOpView / CheckOpView / ExpireOpView / ResetExpiryOpView
        ├── terminal/                 # 远程终端 (一级菜单, 多标签会话中心): TerminalView 多标签 Hub + TerminalPane 单会话组件
        ├── scheduled-task/           # ScheduleListView / ScheduleFormView (新建) / ScheduleDetailView (集成编辑 + 执行历史)
        ├── process/                  # ProcessListView / ProcessCreateView / ProcessDetailView / ProcessLabelView (服务标签) / ProcessPatternWizardView (特征匹配单页, 不进菜单) / **ProcessImportView (服务批量导入 V21, 不进菜单 — 列表页头「导入服务」进入)**
        ├── systemd/                  # SystemdListView / SystemdCreateView / SystemdDetailView (V10, systemd 服务纳管; 标签复用 process_label 不建标签页)
        ├── file/                     # 文件管理 (V13; V13.1 一级菜单, 2026-10-16 起归「文件管理」菜单组 order 10): FileManagerView 路由壳 (新建浏览向导 + query 状态同步) + FileManagerPanel 浏览面板
        ├── file-dist/                # 文件分发 (V22-V24, 2026-10-16; 「文件管理」菜单组 order 20): FileDistListView 列表 / FileDistDetailView 详情一页流 (草稿+预检+执行+行级结果) / FileDistHelpView 帮助页 (独立路由, 不进菜单)
        ├── task/                     # TaskListView / TaskDetailView / ItemDetailDrawer
        ├── auth/                     # LoginView / RegisterView / PendingApprovalView (30s 轮询 /auth/me)
        ├── admin/                    # UserListView (含待审 tab + UserRolesCell + 「分配角色」AssignRolesDialog; **admin/users 与 admin/users/pending 双路由共享组件 — 菜单互跳时组件复用 setup 不重跑, tab/数据刷新由 route.name watch 驱动, 页头标题随 tab**) / SessionListView / LoginLogView (5 维筛选) / **RolePermissionView (角色与权限 v3: 角色卡片墙总览 — 预置/自定义/高危/涉敏感徽标 + 继承链标签 + 「继承设置」parents 编辑 (43_048 环→toast, ADMIN 卡锁定不可编辑) → 授权树 own+inherited — 继承点勾选置灰禁改 + 「继承自 X」徽标, 保存仅写 own, 搜索/只看有变更开关 + 草稿状态栏/diff 抽屉/发布/快照/ABAC 条件编辑; **第三 tab「策略视图」(Policy Inspector PV1-7: CasbinPolicyView 纯只读 — 模型驱动表格(列=policyTokens 派生, 组件内禁硬编码 token 名) × 生效/草稿/差异三口径 × 结构/文本双视图(文本单向不可回导); 快照洞察=行内预览 80% Dialog(默认对照当前生效差异, g 空态+叠加当前 g 参考) + kind 徽标/operator 列 + 手动建快照/改备注; 发布弹窗带选填 remark(≤255, 零变化发布提示"备注仅落审计")**) / PermissionSimulateView (权限仿真: 正向模拟 + 权限反查矩阵, 支持 ?tab=effective&userId= 预填反查)**
        └── system/                  # AboutView (系统信息) + ApiDocsView (内嵌 swagger-ui)
```

## `router/` + `layouts/` + `main.ts`

| 文件 | 作用 |
|---|---|
| `router/routes.ts` | 路由总表和导航元数据唯一事实源：title/menu/activeMenu/breadcrumbParent/**requiredPerm（SPEC_PERMISSION_SYSTEM §6 单权限点编码, 替代 requiredRoles — 映射 SPEC §1 目录, 无角色特判）**；**所有 path 不含 `/app/` 前缀**；**2026-10-16 新增 `/file-dist` 三路由**并把「文件管理」升级为**二级菜单组**（`menu.section: 'files'`）；**2026-11 新增 `/admin/simulate`（权限仿真, 系统组 order 16, `admin:role:manage`）** |
| `router/navigation.ts` / `meta.d.ts` | 由 routes 派生主菜单/辅助菜单、active item 和多级面包屑；**`buildNavigation` 按 permissions 过滤 `requiredPerm`**（空 = 不限制；无 ADMIN 特判）；RouteMeta 强类型声明；菜单组类型是字面量联合，加组必须同步 `meta.d.ts` 否则 TS 报错 |
| `router/index.ts` | `createWebHistory`，base 根据 `import.meta.env.PROD` 切换 `/app/`（prod）或 `/`（dev）；scrollBehavior 滚顶；`afterEach` 把 `<页面> · StonePlus` 同步到 `document.title` |
| `layouts/DefaultLayout.vue` | route meta 驱动侧栏（工作台/资产/**SSH账号管理**/运维作业/任务中心 + 底部系统信息）和多级面包屑；顶栏含折叠按钮 + TimezonePicker；RouterView **无过渡**（多根 SFC 约束）；Logo 按钮可点击返回工作台 |
| `main.ts` | 启动顺序：Pinia → Router → Element Plus (zh-cn) → 全局注册所有 Element Plus Icons；导入 `styles/index.scss` 触发 design token + 全局样式 |
| `src/assets/` | 图片一律走 Vite 资源管线（内容 hash → 落 `/assets/`）：登录页 hero 图 `src/assets/login-hero.webp` 用 import + SFC CSS `v-bind` 注入，favicon 在 `index.html` 写 `href="/src/assets/favicon.svg"` 由 Vite 自动改写。**别放 `public/` 用根路径引用**：prod fatjar 下 `AuthFilter` 只白名单 `/assets/**` + `/index.html` + `/app/**`（白名单正文见 [auth-user.md](../backend/auth-user.md)），根路径 public 文件未登录访问直接 401 —— 旧 `url('/login-hero.png')` 与 `/favicon.svg` 生产实测长期 401（hero 只因图色贴近 `#0b1b3d` 没被发现）。**可再编辑的源图（大 PNG）放 `docs/assets/`**（如 `docs/assets/login-hero.png`）：`public/` 是构建输入，留在那儿会原样拷进 fatjar（2026-12-15）|


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 前端页面 — 主机与终端：[`views-host-terminal.md`](views-host-terminal.md)
- 前端页面 — 账号、运维与调度：[`views-account.md`](views-account.md)
- 前端状态与常量：[`state-constants.md`](state-constants.md)
