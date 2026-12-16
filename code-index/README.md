# StonePlus 代码索引

> **目的**：快速定位代码的作用；不替代源码本身。
> **不包含**：过度细节 / 实现原理 / 字段定义 —— 这些读源码更准。
> **关于 `docs/` 引用**：本索引中出现的 `docs/SPEC_*.md` / `docs/DESIGN_*.md` 是内部设计文档，未随开源仓库发布（开源版只保留已收敛进本索引的结论）；对应文件在原始私有仓库中。
> **更新约定**：新增 / 删除 / 迁移文件后，在对应模块文件补 / 删一行描述；模块归属变了就更新本文件的路由表。**不要写"已经过时"的明细描述。**

技术栈基线（写于根目录 AGENTS.md，入口指引的唯一真相源）：Spring Boot 3.5 + JDK 21 + MyBatis-Plus 3.5.9；无 Sa-Token / Security；鉴权=Filter 认证 + jCasbin 授权（SPEC_PERMISSION_SYSTEM，2026-11-03 起 casbin 唯一权威，原 @RequiresRole/AOP 已删）。

---

## 0. 怎么用（先读这段）

本索引是**三层结构**，对应「多级缓存」：**不要从头读任何一个文件**。

| 层级 | 位置 | 体量 | 什么时候读 |
|---|---|---|---|
| **L0 路由表** | 本文件 | ~12 KB | **每次都先读**——查「某个功能/类该看哪个文件」 |
| **L1 模块索引** | `backend/` `frontend/` | 每个 7–38 KB | 定位到模块后，只读那一个文件 |
| **L2 专题设计** | `crosscutting/` | 每个 6–35 KB | 需要跨模块链路 / 决策原因时按需读 |
| **L3 源码** | `src/` `stonePlusWeb/src/` | — | 最终真相 |

**典型用法**：在本文件用「路由表」搜关键词 → 打开命中的 1 个 L1 文件 → 再跳源码。**绝大多数问题只需要读 1 个文件。**

> 2026-10-20 之前，这里是两个巨型文件（后端 568 KB / 1635 行、前端 141 KB / 616 行）。
> 现按 `backend/` `frontend/` `crosscutting/` 三层组织，**单文件上限 60 KB**；拆分前的历史内容已随归档一并移除。
> 文件清单与体量不用手抄——`bash code-index/tools/verify.sh` 每次都会打印全量清单并校验收录完整性。

---

## 1. 路由表：我想找 → 去看哪个文件

### 1.1 按功能关键词（后端）

| 我要找 | 去读 |
|---|---|
| 密码延期 / `chage` / `resetExpiry` | [`backend/host-account.md`](./backend/host-account.md) |
| 批量改密 / `changePassword` / `chpasswd` | [`backend/host-account.md`](./backend/host-account.md) → [`backend/host-ops.md`](./backend/host-ops.md) |
| SSH 账号 CRUD / 账号标签 / 导入导出 | [`backend/host-account.md`](./backend/host-account.md) |
| 账号实体 / 枚举 / DTO | [`backend/host-account-model.md`](./backend/host-account-model.md) |
| 主机 CRUD / 分页筛选 / 资产档位 / 主机标签 | [`backend/host-asset.md`](./backend/host-asset.md) |
| 主机采集（`collectHostInfo`） | [`backend/host-asset.md`](./backend/host-asset.md) → [`backend/host-ops.md`](./backend/host-ops.md) |
| SSH 校验（`checkSsh`）/ 到期查询（`getExpireTime`） | [`backend/host-ops.md`](./backend/host-ops.md) |
| 线程池 / 反压 / Pipeline 编排 | [`backend/ssh-core.md`](./backend/ssh-core.md) + [`crosscutting/ssh-pipeline.md`](./crosscutting/ssh-pipeline.md) |
| 异步任务提交 / 重试 / 取消 / 子项 | [`backend/task-schedule.md`](./backend/task-schedule.md) + [`crosscutting/task-lifecycle.md`](./crosscutting/task-lifecycle.md) |
| Quartz 定时调度 / cron | [`backend/task-schedule.md`](./backend/task-schedule.md) |
| 进程纳管 / 状态机 / confirm-bind | [`backend/process-managed.md`](./backend/process-managed.md) |
| 服务拓扑 / 集群 / 逻辑服务 / 实例归属绑定 | [`backend/topology.md`](./backend/topology.md) |
| 进程实体 / 枚举 / DTO | [`backend/process-model.md`](./backend/process-model.md) |
| 探活 / 漂移自愈 / REBIND / UNTRACKED | [`backend/process-health.md`](./backend/process-health.md) |
| 进程启停 op / 错误码 30_080~30_083 | [`backend/process-ops.md`](./backend/process-ops.md) |
| systemd 纳管 / unit 发现 / 状态同步 | [`backend/systemd.md`](./backend/systemd.md) |
| WebShell / 交互式终端 | [`backend/terminal.md`](./backend/terminal.md) |
| 远端文件浏览 / 上传 / 下载 / 在线编辑 | [`backend/file.md`](./backend/file.md) |
| sudo 高权限文件通道 / `FileIo` 抽象 | [`backend/file.md`](./backend/file.md) |
| 文件分发 / Excel 模板 / 预检 | [`backend/distribution.md`](./backend/distribution.md) |
| 服务发版 / 制品库 / 落位试算 / 发布单生命周期与回滚（30_16x） | [`backend/release.md`](./backend/release.md) |
| 服务重启（独立功能：重启单 STOP→START→VERIFY，30_18x） | [`backend/restart.md`](./backend/restart.md) |
| 登录 / 注册 / RBAC / 会话 / 登录审计 | [`backend/auth-user.md`](./backend/auth-user.md) |
| 引用数据 / 下拉 / 选机抽屉 / 字典（options 通道） | [`backend/option.md`](./backend/option.md) + [`frontend/api.md`](./frontend/api.md)（`api/options.ts`） |
| 工作台聚合统计 / 档位分桶口径 | [`backend/workbench-support.md`](./backend/workbench-support.md) |
| AES 加密 / ResultCode / 统一响应 / JSON 工具 | [`backend/platform.md`](./backend/platform.md) |
| 远端失败关键词判定（sudo / chpasswd） | [`backend/workbench-support.md`](./backend/workbench-support.md)（`support/`） |
| 非交互 SSH 命令会话 | [`backend/ssh-shell.md`](./backend/ssh-shell.md) |

### 1.2 按功能关键词（前端）

| 我要找 | 去读 |
|---|---|
| HTTP 客户端 / Result 解包 / 类型派生 | [`frontend/api.md`](./frontend/api.md) |
| 路由表 / 守卫 / 布局 | [`frontend/structure-router.md`](./frontend/structure-router.md) |
| 时区 / 错误码映射 / 导出 / 弹窗等工具 | [`frontend/utils.md`](./frontend/utils.md) |
| Pinia store / 枚举元数据 `_META` | [`frontend/state-constants.md`](./frontend/state-constants.md) |
| 通用组件 / 业务组件 | [`frontend/components.md`](./frontend/components.md) |
| 主机列表 / 详情 / 筛选 | [`frontend/views-host-terminal.md`](./frontend/views-host-terminal.md) |
| 远程终端页 | [`frontend/views-host-terminal.md`](./frontend/views-host-terminal.md) |
| 账号清单 / 运维操作 / 定时调度页 | [`frontend/views-account.md`](./frontend/views-account.md) |
| 进程纳管页 / systemd 页 | [`frontend/views-process.md`](./frontend/views-process.md) |
| 服务台账页（覆盖矩阵 / 详情页 / 发布单元 / 集群与服务集） | [`frontend/views-topo.md`](./frontend/views-topo.md) |
| 发版管理页（列表 / 向导 / 详情 / 回滚确认流） | [`frontend/views-release.md`](./frontend/views-release.md) |
| 重启管理页（列表 / 两步向导 / 详情三胶囊链） | [`frontend/views-restart.md`](./frontend/views-restart.md) |
| 文件管理页 / 文件分发页 | [`frontend/views-file.md`](./frontend/views-file.md) |
| 任务中心 / 系统信息页 | [`frontend/views-task-system.md`](./frontend/views-task-system.md) |
| 权限点目录 / 角色授权 / 草稿发布 / 权限仿真 / v-permission | [`frontend/structure-router.md`](./frontend/structure-router.md) + [`frontend/api.md`](./frontend/api.md)（`api/permission.ts`） |

### 1.3 跨模块（后端 + 前端一起看）

| 我要找 | 去读 |
|---|---|
| 某个业务从入口到落库的完整链路 | [`crosscutting/happy-path.md`](./crosscutting/happy-path.md) |
| 线程池参数 / 安全开关 / 时区 / Result 约定 | [`crosscutting/conventions.md`](./crosscutting/conventions.md) |
| 「为什么这么设计」——框架 / 鉴权 / 任务层 | [`crosscutting/decisions-core.md`](./crosscutting/decisions-core.md) |
| 「为什么这么设计」——process / systemd / file / 账号改密 | [`crosscutting/decisions-domain.md`](./crosscutting/decisions-domain.md) |
| 「为什么这么设计」——前端 | [`crosscutting/decisions-frontend.md`](./crosscutting/decisions-frontend.md) |

---

## 2. 代码包 → 索引文件（1:1 映射，改代码后据此定位）

### 2.1 后端 `io.github.alablan.stoneplus.*`

| 代码包 | 索引文件 |
|---|---|
| `common/` `config/` `support/` | [`backend/platform.md`](./backend/platform.md) |
| `auth/` `user/` `permission/` | [`backend/auth-user.md`](./backend/auth-user.md) |
| `option/`（通道 SPI + Controller）+ `host/option/` + `process/option/`（Provider） | [`backend/option.md`](./backend/option.md) |
| `ssh/core/` `ssh/controller/` | [`backend/ssh-core.md`](./backend/ssh-core.md) |
| `ssh/shell/` | [`backend/ssh-shell.md`](./backend/ssh-shell.md) |
| `host/ops/`（4 个 op 四件套） | [`backend/host-ops.md`](./backend/host-ops.md) |
| `host/` 主机侧 | [`backend/host-asset.md`](./backend/host-asset.md) |
| `host/` 账号侧 | [`backend/host-account.md`](./backend/host-account.md) |
| `host/` 账号实体 / DTO | [`backend/host-account-model.md`](./backend/host-account-model.md) |
| `task/` `schedule/` | [`backend/task-schedule.md`](./backend/task-schedule.md) |
| `process/` 业务 | [`backend/process-managed.md`](./backend/process-managed.md) |
| `topology/` 服务拓扑 | [`backend/topology.md`](./backend/topology.md) |
| `process/` 实体 / DTO / Mapper | [`backend/process-model.md`](./backend/process-model.md) |
| `process/` 探活 | [`backend/process-health.md`](./backend/process-health.md) |
| `process/` ops | [`backend/process-ops.md`](./backend/process-ops.md) |
| `systemd/` | [`backend/systemd.md`](./backend/systemd.md) |
| `terminal/` | [`backend/terminal.md`](./backend/terminal.md) |
| `file/` | [`backend/file.md`](./backend/file.md) |
| `distribution/` | [`backend/distribution.md`](./backend/distribution.md) |
| `release/` 服务发版 | [`backend/release.md`](./backend/release.md) |
| `restart/` 服务重启 | [`backend/restart.md`](./backend/restart.md) |
| `workbench/` + `support/` 明细 | [`backend/workbench-support.md`](./backend/workbench-support.md) |
| `src/test/` 单元测试 | [`backend/tests-unit.md`](./backend/tests-unit.md) |
| `src/test/` 集成测试 | [`backend/tests-it.md`](./backend/tests-it.md) |
| `src/test/` 领域与链路测试 | [`backend/tests-domain.md`](./backend/tests-domain.md) |

### 2.2 前端 `stonePlusWeb/src/`

| 代码目录 | 索引文件 |
|---|---|
| 根 + `router/` + `layouts/` + `directives/` | [`frontend/structure-router.md`](./frontend/structure-router.md) |
| `api/` | [`frontend/api.md`](./frontend/api.md) |
| `utils/` | [`frontend/utils.md`](./frontend/utils.md) |
| `composables/` `stores/` `constants/` `types/` | [`frontend/state-constants.md`](./frontend/state-constants.md) |
| `components/` | [`frontend/components.md`](./frontend/components.md) |
| `views/host/` `views/terminal/` | [`frontend/views-host-terminal.md`](./frontend/views-host-terminal.md) |
| `views/account/` `views/operation/` `views/scheduled-task/` | [`frontend/views-account.md`](./frontend/views-account.md) |
| `views/process/` `views/systemd/` | [`frontend/views-process.md`](./frontend/views-process.md) |
| `views/topo/` 服务台账 | [`frontend/views-topo.md`](./frontend/views-topo.md) |
| `views/release/` 发版管理 | [`frontend/views-release.md`](./frontend/views-release.md) |
| `views/restart/` 重启管理 | [`frontend/views-restart.md`](./frontend/views-restart.md) |
| `views/file/` `views/file-dist/` | [`frontend/views-file.md`](./frontend/views-file.md) |
| `views/task/` `views/system/` | [`frontend/views-task-system.md`](./frontend/views-task-system.md) |
| `src/test/` + `*.spec.ts` | [`frontend/tests.md`](./frontend/tests.md) |

---

## 3. 文件结构与写作约定

```
code-index/
├── README.md                       ← L0 路由表（本文件）
├── backend/                        ← L1 后端模块索引
├── frontend/                       ← L1 前端模块索引
├── crosscutting/                   ← L2 跨模块专题
└── tools/verify.sh                 ← 一致性自检脚本
```

**每个 L1/L2 文件的固定骨架**：

1. 头部：代码位置 / 职责 / 层级
2. 正文：从旧索引搬运的章节（标题已重排编号）
3. 尾部：`## 相关文件` —— 指向其它索引文件的链接

**写作约定**（防止再长回一个巨型文件）：

- **一行一类**：类清单表的每行控制在 ~120 字符内；实现细节与字段定义交给源码。
- **只记「源码里读不到的东西」**：契约、不变量、坑、决策原因。源码 javadoc 已有的一律不重复。
- **不重复**：同一条信息只存在于一个文件；跨文件用链接指过去。
- **§ 交叉引用**：写 `§x.y` 时必须指本索引内的章节；指 SPEC 文档时写 `SPEC §x.y`。拆分后 § 编号已失效，遇到旧的 § 引用以本文件的路由表为准。

---

## 4. 自检

```bash
bash code-index/tools/verify.sh
```

检查项：每个 L1 文件都在路由表里、路由表里的链接都存在、没有指向已删除文件的死链、体量超过 60 KB 的文件会被点名。

改完代码 / 索引后跑一次。挂了就是索引与代码脱节了。
