# StonePlus Web (Frontend)

StonePlus 的前端项目，基于 **Vue 3 + Vite 6 + Element Plus + TypeScript**。

后端项目在 `../` (Spring Boot 3.5 + JDK 21)。

## 技术栈

| 维度 | 选型 |
|------|------|
| 框架 | Vue 3.5 (`<script setup>` + Composition API) |
| 构建 | Vite 6 |
| UI 库 | Element Plus 2 |
| 路由 | Vue Router 4 (history 模式, base=`/app/`) |
| 状态 | Pinia |
| HTTP | axios + Result 自动解包 |
| 时间 | dayjs + utc/timezone 插件 |
| 类型 | openapi-typescript 从 `/v3/api-docs` 自动生成 |

## 开发

```bash
# 安装依赖
pnpm install

# 开发服务器 (5173, 通过 vite proxy 转发 /api → 后端 8080)
pnpm dev

# 类型检查
pnpm type-check

# ESLint
pnpm lint

# 格式化
pnpm format

# 重新生成后端类型 (需后端在 8080 跑着)
pnpm gen:api

# 构建生产产物 → dist/
pnpm build
```

## 双部署形态

### 1. 单 jar (fatjar) — 推荐

前端构建产物被嵌入 Spring Boot fatjar，启动后所有访问都走一个端口。

在**后端项目根目录**执行一条命令即可，前端由 Maven 自动构建，无需先跑 `pnpm build`：

```bash
# 自动: pnpm install → pnpm build → dist/ 拷进 target/classes/static → 打 fatjar
mvn clean package -DskipTests

# 启动
java -jar target/stone-plus.jar
# 访问 http://localhost:8080/app/
```

Maven 在 `prepare-package` 阶段驱动前端构建（配置见 `pom.xml` 的 `frontend.dir`）：`maven-clean-plugin` 清 `target/classes/static` → `exec-maven-plugin` 跑 `pnpm install`（bash 守护，node_modules 存在则跳过）+ `pnpm build` → `maven-resources-plugin` 拷 `dist/` 进 `target/classes/static` → `repackage` 打进 `BOOT-INF/classes`。
pnpm install 用 bash 守护避免每次完整安装，**增量构建省 5-15s**。

> **前置依赖**：本机需 pnpm + node ≥ 20（exec-maven-plugin 走系统 pnpm，不自下载）；bash 守护在 Mac/Linux 原生 OK，Windows 用 Git Bash/WSL。
>
> **2026-09-08 起**：旧的「`pnpm build` → `./scripts/copy-frontend.sh --clean` → `mvn package`」三步流程已废弃，
> `scripts/copy-frontend.sh` 标记 DEPRECATED，不再参与构建。

### 2. 独立 nginx — 前后端分离部署

```bash
pnpm build
# 把 dist/ 部署到 nginx 目录

# nginx 配置示例 (反向代理 + SPA fallback)
server {
    listen 80;
    server_name stone-plus.example.com;
    root /var/www/stone-plus;
    index index.html;

    location / {
        try_files $uri $uri/ /index.html;  # SPA fallback
    }

    location /api/ {  # 如果后端用 /api 前缀
        proxy_pass http://localhost:8080/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
    }
}
```

> 当前后端未启用 `/api` 前缀, 路径如 `/host/page`, `/tasks/{id}` 直接挂载. nginx proxy_pass 配 `http://backend:8080;` 即可.

## 目录结构

```
src/
├── api/                # axios 封装 + 业务 API 函数 (类型全部从 schema.d.ts 派生)
├── components/
│   ├── business/       # 业务组件 (HostFormDialog, ImportTaskRows)
│   └── common/         # 通用组件 (StatusTag, TaskStatusBadge, TimezonePicker, ...)
├── composables/        # useTaskPolling 等可复用 hooks
├── constants/          # enums, timezones, api URLs
├── layouts/            # DefaultLayout (侧边栏 + 顶栏 + 内容区)
├── router/             # 路由表 (routes.ts + index.ts)
├── stores/             # Pinia (settings 时区等)
├── styles/             # 全局样式
├── types/              # Result<T>, PageResult<T>, PageQuery
├── utils/              # request (axios), datetime (dayjs), stream (流式下载), download
└── views/              # 页面
    ├── host/           # HostListView, HostDetailView, HostLabelView
    ├── account/        # AccountListView, AccountDetailView, AccountCreateView, AccountImportView
    ├── operation/      # CollectOpView, CheckOpView, ExpireOpView
    ├── task/           # TaskListView, TaskDetailView
    └── system/         # AboutView
```

## 时区约定

- **后端永远存 UTC** (Jackson Instant 序列化为 ISO-8601 `2026-07-15T03:14:25.123Z`)
- **前端展示时按用户选择的时区渲染** (默认 `Asia/Shanghai`, 顶栏可切换)
- 时区切换通过 Pinia store (`useSettingsStore`) + dayjs `.utc().tz(tz)` 实现
- 提交表单时, 用户输入的本地时间用 `toUtcIso()` 转 UTC ISO 发回后端

## 已知 gap (待后端补)

| 项 | 状态 | 影响 |
|----|------|------|
| `HostDetailVO.labelIds` | 后端未返回 | 主机列表 / 详情页"标签"列暂不可见; 用编辑功能维护 |
| `TaskVO.triggerReason` | 字段在 attributes_json, schema 未生成 | 任务列表 / 详情不展示 trigger reason |

## 备注

- 路由 base 是 `/app/` (prod) 或 `/` (dev), 与后端 `SpaFallbackController` 对齐, 避免和后端 `/host/*` 等 controller 路径冲突
- API 响应格式 `Result<T>` 在 `src/utils/request.ts` 自动解包, 业务代码拿到的是 `T` 而不是 `Result<T>`
- schema.d.ts 是 generated 文件, 后端改 VO 后跑 `pnpm gen:api` 重新生成
