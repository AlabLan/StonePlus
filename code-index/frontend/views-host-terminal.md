# 前端页面 — 主机与终端

> **代码位置**：`stonePlusWeb/src/views/host/` + `views/terminal/`
> **职责**：主机资产列表 / 详情 / 筛选，远程终端多标签会话中心。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `views/` — 页面

### 主机 `views/host/`

| 文件 | 作用 |
|---|---|
| `HostListView.vue` | 主机分页表 + 筛选条（**B 方案两级筛选 2026-09-21 下午**: 主行只留 关键字/状态/标签 三个高频条件, 查询/重置/「更多筛选」按钮组 `margin-left:auto` 钉在右端位置恒定; 低频的 架构/发行版/配置(CPU·内存·磁盘) 收进「更多筛选」popover —— 按钮带已启用计数 `(N)`, 面板内标签列定宽对齐 + 「清空高级筛选」(清完自动重查); 改前 8 个条件 inline 流式排列必换行且换行点撞运气, 这是布局根因；**标签多选 + 全部/任一 语义开关 2026-09-09, 空态文案随模式点破语义**；**配置档位选项直接取 `CPU_CORE_BUCKETS` / `MEMORY_BUCKETS` / `DISK_BUCKETS`, 与工作台看板同源、含「未采集」档**；**架构 / 发行版下拉**: 选项来自 `GET /host/filter-options`（数据驱动, 空库为空）; 发行版 value 是 `dist|version` 组合串, 下发给后端时拆成两个精确参数 —— 用 `|` 而非空格是因为 os-release 取值可能自带空格（`20.04.6 LTS`）; 关键字模糊匹配 **ip / 主机名 / 架构 / 发行版 / 版本**）+ V6 标签列（labelIds → 全量标签 map 渲染 el-tag）；**资产列 2026-09-21: 删「系统」(`osType` 是建机默认值不是采集值, 实测 351/351 全是 Linux)、删「来源」(`createdSource` 进详情页看, 列表不给位置)、加「发行版·版本」(`osVersionText` 组合 dist+version, 半有半无时只显示有值的那个) / 「架构」/ 「配置」(`formatHostSpec` 渲染 `32 核 · 内存 62.8 GB · 磁盘 3.7 TB` (内存/磁盘带标签防单位撞车), CPU 用**逻辑核**与分档口径一致)**；行操作列「详情 link」+「更多 ▾」展开（采集 / 编辑 / 删除，删除走 ElMessageBox 二次确认） |
| `HostDetailView.vue` | 3 个 tab：基本信息（含 V6 标签展示）/ 资产信息（14 字段采集结果）/ 账号（挂此 host 的账号列表 + 跳详情 + **每行「文件」入口（V13, 跳 /files, `hasPermission('file:view')`）+「远程终端」入口（`hasPermission('terminal:use')`，v3 权限点口径替代"非 GUEST"判断）**）；编辑 HostFormDialog 传全量标签 + host.labelIds 回显（V6 解除"隐藏覆盖"封锁）；页头主动作「采集资产」+ 「更多」下拉（编辑 / 删除走 ElMessageBox 二次确认）；**资产信息 tab 的「内存」「磁盘」用 `utils/capacity` 自动换单位 (2026-09-21: 显示 `62.8 GB` / `3.7 TB` 而非裸 `64265` / `3798`, label 去掉 `(MB)`/`(GB)` 后缀；原始值仍可在任务详情的采集 `resultData` 里看到)** |
| `HostLabelView.vue` | 主机标签分页 + 新建/编辑/删除（颜色选择器）；行操作列「更多 ▾」（编辑 / 删除，删除走 ElMessageBox 提示会清空所有主机的该标签关联） |
| `AccountLabelView.vue` | 账号标签分页 + 新建/编辑/删除（V6，镜像 HostLabelView；删除提示清空所有账号的该标签关联） |

### 远程终端 `views/terminal/` (WebShell v0.4, 多标签会话中心)

> **后端无 REST 接口** — 纯 WebSocket 协议 (`/ws/terminal`), 见后端索引 [`terminal.md`](../backend/terminal.md) / [`happy-path.md`](../crosscutting/happy-path.md).
> 形态: **侧栏一级菜单「远程终端」**(工作台后 order 5, icon Connection, 路由 `requiredPerm: 'terminal:use'`) → 多标签会话中心,
> 每标签一个 (主机, 账号) 终端会话, 可切换/关闭; 顶部「新建会话」先选主机再选账号.
> 外部入口 (主机详情账号 tab / SSH账号清单行 / SSH账号详情页头) 统一跳 `/terminal?hostId&accountId` 预开对应会话标签 (同目标已开则激活, 不重复开); **服务详情页「终端」按钮 2026-11-10 跳 `/terminal?hostId&accountId&cwd&fromPath&fromTitle` — 建连后自动 cd 部署目录, 工具条「返回服务详情」回程; 回程键名用 fromPath (query.from 保留给 taskFromTargets 来源枚举, 2026-11-10 改名避免双语义)**.

| 文件 | 作用 |
|---|---|
| `views/terminal/TerminalView.vue` | 多标签中心: tabs (el-tabs card closable, 标签标题 `ip · 用户名` + 连接状态点) + 新建会话 dialog (选主机 `listEnabledHosts` → 选该主机账号 `pageAccounts`, 空主机/空账号引导提示) + URL query 预开 (watch immediate, consumedQueryTarget 防重复; **2026-11-10 query 扩展 cwd/fromPath/fromTitle — 服务详情页「终端」按钮带入; 去重键纳入 cwd/fromPath → 同机同账号不同部署目录各开各的标签; fromPath 只认 `/` 开头站内路径**) + 空态引导; 关闭标签自动激活相邻; 切标签 v-show 不卸载 (后台会话保持连接) |
| `views/terminal/TerminalPane.vue` | **单会话组件** (每标签一个实例): 原单会话逻辑下沉 — xterm.js 深色终端 + fit/ResizeObserver 自适应 + 会话级工具条 (状态点 + 断开/重新连接 + **「文件」按钮 V13.1 跳 /files 同 hostId/accountId, 终端↔文件互跳** + **「选中即复制 + 双击引用输入」一体图标开关 (2026-11-10, settings.copyOnSelect 全局共享持久化)** — 按钮**带动态文字「已开/已关」** (primary/info 双态, 状态不靠辨色); 开 = 拖选/双击/三击自动进剪贴板 + **双击选词后把"刚选中的那个词"粘贴到光标处** (选词+复制+粘贴三连, 鼠标版 bash ESC+.; 走 `term.paste` 与 Cmd+V 同路径, 词无换行不会误执行; **粘贴延迟 100ms + mousedown 取消 — 防三击选行被双击粘贴干扰, 慢三击会漏防误粘一个词**; 粘贴后 clearSelection 清高亮 + **`term.focus()` 拉回键盘焦点 (2026-11-15 修: HTTP 无 clipboard API 时复制走 execCommand 降级, 焦点被临时 textarea 抢走 → 词粘上了键盘却没反应得再点一下; 根治在 `useClipboard.execCommandCopy` 还原 activeElement, 这里兜底)**; 代价: 双击不再能"只复制不输入")) + 状态覆盖层 (connecting / 服务端原因+重连 / 断开+兜底提示); **复制链路: 平时 Cmd+C/Ctrl+C 靠 xterm 原生 copy 事件 (选区在 canvas 内, 浏览器无原生选区, 右键菜单 Copy 置灰不可用); 开关开启时 `onSelectionChange` → `copyTextSilently` 静默写剪贴板, 同值跳过防拖选高频重复**; props hostId/accountId/**cwd?/from?/fromTitle? — 2026-11-10: cwd 有值 → started 帧后向 shell 注入 `cd '<单引号转义路径>' && pwd\r` (cd 后串 pwd 让用户看到落点, cd 失败 && 短路不显假路径; 后端零改动; 走标准输入与手敲同路径, 审计照记这条命令; 路径不存在远端报错停在原目录, 不做前端预校验; WS 按序保证注入先于用户输入; 重连重新注入); from 有值 → 工具条「返回{fromTitle}」按钮跳回来源页 (离开终端页即断连, 与文件按钮同语义)**, 标题由父解析; emit phase-change 供父标签状态点 |
| `composables/useTerminalSocket.ts` | WS 生命周期封装: `buildTerminalWsUrl` (纯函数: origin 协议 http→ws / https→wss + query token) + `useTerminalSocket` (connecting → started 帧 → open; Binary 出站=远端输出 / Text 入站=resize 控制帧; send 用 TextEncoder UTF-8 编码输入零破坏; 主动 close 不触发 onClosed / 服务端关闭触发 onClosed; 旧连接晚到消息丢弃) |
| `constants/api.ts` `WS_TERMINAL_PATH` | `/ws/terminal` 路径常量 (与后端 `AuthFilter.WS_TERMINAL_PATH` 保持一致; 不经 axios) |
| `vite.config.ts` `/ws` proxy | dev WebSocket 升级代理 (必须 `ws: true`), 终端 WS 同源指向 5173 后转发 8080; optimizeDeps 预编译 `@xterm/xterm` + `@xterm/addon-fit` |
| `vite.config.ts` 的 `optimizeDeps.include` 不能给 `@codemirror/legacy-modes` 写 glob (2026-09-16 实测) | 写 `'@codemirror/legacy-modes/mode/*'` 会让 **dev server 直接起不来** —— 该包的 `exports` 只有 `./mode/*` 与 `./package.json`, **没有 `.`**, 而 Vite 展开 glob 前需要先解析包根 → `Error: Failed to resolve entry for package "@codemirror/legacy-modes" ... Missing "." specifier`。**必须逐个列具体子路径** (shell / nginx / properties / dockerfile / toml / go, 与 `codeLanguageLoader.ts` 的 case 一一对应)。⚠️ **这个错只在 dev 出现**: `pnpm verify`(type-check + lint + vitest) 与 `vite build` 都不走这条路径, 所以"verify 全绿"不代表 dev 能起 —— 只有在 lockfile 变化 / `node_modules/.vite/deps` 被清掉后重新预构建时才暴露。对照证据: 同一份 include 里的 `element-plus/es/components/**` 能正常展开出 3286 个产物 (它有 `.` 导出) |

**协议对照** (与后端 TerminalWebSocketHandler 一致): 入站 Binary=键盘输入原始字节; 入站 Text=`{"type":"resize","cols","rows"}`; 出站 Binary=远端 shell 输出; 出站 Text=`{"type":"started","sessionId"}` / `{"type":"error","message"}` (message 已面向用户, 直接展示).
**用户可见文案原则**: 不透出 SSH/WebSocket/PTY 等实现术语 — 连接中=「正在连接」, 服务端拒绝展示原因+重连, 断开=「连接已断开」+兜底提示"刷新页面或重新登录再试" (无法区分 token 失效与服务端回收). 会话并发上限沿用后端 (单用户 3 / 全局 50), 超限由服务端 error 帧提示, 前端不重复实现配额.


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 前端通用组件：[`components.md`](components.md)
- WebShell 交互式终端：[`terminal.md`](../backend/terminal.md)
- 主机资产域：[`host-asset.md`](../backend/host-asset.md)
