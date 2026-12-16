# 前端页面 — 文件管理与文件分发

> **代码位置**：`stonePlusWeb/src/views/file/` + `views/file-dist/`
> **职责**：远端文件浏览 / 上传 / 在线编辑，以及文件分发模板导入、预检与执行。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### 文件管理 `views/file/` (V13; V13.1 起一级菜单, 2026-10-16 起归「文件管理」菜单组 order 10)

> **入口**: **侧栏一级菜单「文件管理」**(V13.1, 空态引导「开始浏览」选主机→选账号, 与终端同模式) + SSH账号清单行「文件」+ 账号详情页头「文件管理」+ 主机详情账号 tab 行「文件」(均 scope=HOST) + 通用服务详情页头「文件」(scope=PROCESS_DEPLOY + scopeId + `switchable=1` 可切"部署目录/整台机器") + **远程终端会话工具条「文件」按钮 (V13.1 互跳)**。
> 路由 `/files`, 位置/入口全在 URL query (`?hostId&accountId&scope&scopeId&path`) — 刷新不丢、可分享深链 (§11.2.2)。
> 权限是远端真实权限: readable/writable 服务端近似预判定 → 按钮置灰 + tooltip 说明判定局限 (§11.2.3); 错误码 30_11x 映射在 `utils/errorMessage.ts`。
> **上传 (V13.3)**: 拖入 → 聚合预检 (`POST /files/upload-precheck`, 只发文件名) → 无同名直接传 / 有同名弹 `UploadConflictDialog` 决策 → 再传。预检失败一律降级为直接上传 (预检是优化不是门槛); 后端 `upload` 的 exists 预判保留兜底, 兜住"预检到上传之间"远端冒出同名的窗口期 (该窗口 ≈ 整个文件传输耗时)。

| 文件 | 作用 |
|---|---|
| `FileManagerView.vue` | 路由壳: **「新建浏览」向导 (V13.1, 选主机 listEnabledHosts → 选账号 pageAccounts, 镜像终端新建会话)** + 无 query 时空态引导 + 拉账号信息做 subtitle (**V13.5.2: 所有入口统一 `以 SSH 账号 username @ ip 的身份浏览`** —— 此前 PROCESS_DEPLOY 分支提前 return"已锁定"文案跳过了身份; 部署目录入口追加"服务的部署目录（已锁定，不可越界）"); path/scope 变化 `router.replace` 回写 query; **`file` query 参数 (2026-09-10): process 详情「查看启动日志」深链用, 透传为 Panel 的 initialFile prop** |
| `FileManagerPanel.vue` | 浏览面板: **地址栏跳转 (2026-11-28: 输入/粘贴绝对路径回车/「跳转」直达, 与 FileMoveCopyDialog 同款交互; 两行工具栏 — 地址栏 flex:1 在 Row1, 面包屑 CSS order+flex-basis:100% 下移 Row2 整行折行; 跳转收口 navigate(), 高权限子树退出/URL 回写全复用; **loadList 失败一律清旧列表 (旧行与 currentPath 必对不上), 不再只清 30_111)** + 面包屑逐级跳转 (root 按入口语义显示「主目录/部署目录/」; **V13.5.2: 当前级纯文本加粗不可点 + `underline="hover"` + 列表加载失败时从 currentPath 逐级兜底拼接 —— 失败态必须仍可导航, 否则撞墙提示条会把用户锁死**; **「上级」按钮 `Top` 图标, `canGoUp` 排除根与 scope 根**) + 表格 (名称/大小/权限/属主属组/修改时间/操作) + 本页文件名筛选 + 大目录截断警告条 (estimatedTotal + 引导终端 find) + homeUnresolved 提示 + **「终端」按钮 (V13.1, 跳 /terminal 同 hostId/accountId)**; 行操作: 目录点名字进入 / 文件点名字预览 (**V13.5.1: 高权限子树内点文件名自动 elevated 预览**), **更多▾ 永远可点、逐项置灰 (V13.4 PR-4: 「预览 / 复制到…」只要求**源可读**, 「在线编辑 / 移动到… / 重命名 / 权限 / 删除」要求可写; 置灰原因写在菜单底部一行 —— disabled 的 el-dropdown-item 不派发鼠标事件, tooltip 挂不上去。旧版是"无写权限就把整个菜单藏起来", 但复制只要求源可读, 隐藏式门控会让它天然不可用且无法解释)**, **V13.5.1 三个高权限入口: 文件「高权限预览 / 高权限编辑」(无状态按次提权, 只看账号类型置灰) + 目录「高权限浏览」(进入子树会话) — 面板级 sudo 开关已删除**; **V13.6 预览入口统一「先选查看方式」: 点「预览 / 高权限预览 / 文件名」先弹 PreviewModeDialog 选择对话框 (查看末尾=FileTailDialog / 查看开头=FileEditorDialog / X·Esc=取消不发请求), 无单独末尾菜单项 — 不做日志特判 (用户决策: 任何文本文件都可能有两种读法, 靠扩展名猜必错一半); 2026-10-28 从 ElMessageBox 重构为独立对话框: 卡片可点 + 文件上下文 + 尺寸感知推荐 (>5MB 末尾卡「大文件推荐」+回车跟随, ≤5MB 平权回车=开头)**; **V13.6: FileEditorDialog 截断告警保留「改用尾随查看」(emit request-tail → openTail, elevated 沿用编辑器本次打开的身份) — 深链等直接开头预览场景的第二机会**; **V13.5.1 高权限浏览会话: `loadList` 捕获 30_111 且 sudoCapable → 不弹 toast, 清旧列表 + 就地提示条「以 sudo 高权限浏览」一键重试 (反应式入口); 会话绑 `elevatedBrowseRoot` 子树, navigate 跳出自动退出, ⚠️ warning 横幅常驻可手动退出**; 复制 / 移动到… 弹 `FileMoveCopyDialog`; 下载走一次性票据; 新建/重命名 ElMessageBox.prompt + fileNameValidationError; **不做左侧目录树** — 地址栏 + 面包屑覆盖导航, 主机入口可越界到 / 固定树表达不了; **initialFile prop (2026-09-10): onMounted 加载后自动 openEditor(initialPath/scope root + initialFile, 'view') 深链直达文件预览 (调试启动日志入口), 仅初始一次** |

### 文件分发 `views/file-dist/` (V22-V24, 2026-10-16; 「文件管理」菜单组 order 20)

> **入口**: 侧栏「文件管理」组下的「文件分发」(order 20, 与「文件浏览」order 10 同组) + 列表页「帮助」按钮跳独立帮助页。
> 路由: `/file-dist` 列表 / `/file-dist/:taskId` 详情 (props: true) / `/file-dist/help` 帮助 (hideInMenu, activeMenu=/file-dist, breadcrumbParent=/file-dist)。
> **与通用任务系统完全解耦**: 前端只调 `/file-dist/*`, **不碰 `/tasks/*`** —— 自有任务表 + 行表, 轮询走 `useFileDistPolling` 而非 `useTaskPolling`。
> **权限**: 后端 `FileDistController` 类级 `@RequiresPermission("filedist:view")`（写方法 `filedist:operate`）→ 前端路由 `requiredPerm: 'filedist:view'` 对齐（v3：无角色口径，一律权限点）。

| 文件 | 作用 |
|---|---|
| `FileDistListView.vue` | 任务列表页: 页头四操作 (帮助 / 下载模板 / 上传 Excel / 刷新) + 状态筛选 (`FILE_DIST_TASK_STATUS_META`) + 表格 (任务名称 link → 详情, 有 taskName 时副行显示 uploadFileName / 状态 chip / 行数 有效·无效·共 / 预检态 / 操作人 / 创建时间) + **上传弹窗** (选文件 + 任务名称选填 → `importFileDistExcel` 新建草稿) + **删除** (仅 DRAFT 或终态可删, 执行中后端拒) |
| `FileDistDetailView.vue` | **详情一页流** (草稿→预检→执行→行级结果同页, 2026-10-16 刻意不做多页跳转): 页头操作按状态分支 (DRAFT: 预检 / 执行 / 重新上传 Excel / 删除; 终态: 删除) + 任务摘要 `el-descriptions` (状态 / 行数 / 预检 / 操作人 / 执行结果 / 任务信息 / 耗时) + **行集表因果链列序** (2026-10-21 重排: 源 / 目标 / 目标已存在时 / 预检结果 / 预期结果 / 状态 / 传输量 / 耗时 — 声明→事实→推演→实际, 预期与状态相邻可对照 TOCTOU 偏差; **预检结果列五值**: 同名已存在 / 无同名 / 无同名·父目录将创建 / 父目录不存在 / 未预检, 依据 dstExists × dstParentExists × mkdirFlag 推导, sortable 异常优先; 预期结果列 = 预检快照 × 规则的静态推演; 目标列标签: 蓝改名称 + 灰自动创建) + **状态 chip 条** + **同名已存在单 chip** (预检异常子集唯一值得圈出, 带计数 0 置灰) + **常显下拉** (模式 / 目标已存在时, 多选 — 表头漏斗式筛选不可发现已弃用) + 源/目标文本搜索 + **客户端分页** (行数护栏 100, 前端切片) + **命令日志抽屉** (行详情 JSON 渲染) + **执行确认弹窗** (明示"将执行 N 行, 跳过 M 行无效行" + "任务执行后不支持中途取消"); **重新上传覆盖** (带 draftId 走 `importFileDistExcel` 覆盖该 DRAFT, 行集替换重置全部筛选); 轮询与速度估算走 `useFileDistPolling` |
| `FileDistHelpView.vue` | 独立帮助页 (1401 行): **六节** (一功能概述 / 二模板填写说明 / 三单行传输过程 / 四目标已存在时的三种策略 / 五结果查看 / 六常见问题) + **4 张内联 SVG 流程图** (viewBox `0 0 680 150` 与 `0 0 680 380`, 自绘 marker 箭头, 无外部图床依赖) + **可折叠流程明细表** (`el-collapse`); 不进菜单, 由列表页「帮助」按钮进入 |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 远端文件管理：[`file.md`](../backend/file.md)
- 文件分发：[`distribution.md`](../backend/distribution.md)
- 前端通用组件：[`components.md`](components.md)
