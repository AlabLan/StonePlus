# AGENTS.md — StonePlus Agent 通用指引

> 适用于任何在本仓库工作的 coding agent（Claude Code / Codex / Lingma / Cursor / Mavis 等），不预设具体工具。
> 本文件是**唯一入口真相源**：只放"动手前必须知道"的通用内容，深度知识在 `code-index/`。
> [CLAUDE.md](CLAUDE.md) 是指向本文件的壳（Claude Code 读它）——通用内容改这里，别往 CLAUDE.md 复制。
> 某个工具的行为差异只写进文末「Agent-Specific Notes」，格式见「文档维护规则」。

---

## 0. 读码先读索引（`code-index/`）

1. 找功能 / 找包 → [`code-index/README.md`](code-index/README.md)（L0 路由表，含全部主题索引）→ 只读命中的 **1 个** L1/L2 文件 → 再跳源码。别从头通读 index。
2. index 三层：`README.md`（路由）→ `backend/` `frontend/`（模块）→ `crosscutting/`（跨模块专题）。
3. **改代码后同步对应 index 文件**（补/删一行描述），并跑 `bash code-index/tools/verify.sh`（挂了 = index 与代码脱节）。
4. index 只记「源码读不到的东西」（契约 / 不变量 / 坑）；实现细节以源码为准，**同一事实不要在 AGENTS.md 和 index 各写一遍**。

> 加 SSH op 之前先查 `host/ops/`、`systemd/ops/`、`process/ops/`——既有 op 覆盖 80% 场景，照着抄。

## 1. 技术栈基线

Spring Boot 3.5 + JDK 21 + MyBatis-Plus 3.5.9；前端 Vue 3.5 + Vite 6 + Element Plus 2 + TypeScript（`stonePlusWeb/`，pnpm）。依赖以 `pom.xml` 为准；降级陷阱与已移除依赖清单见 [`conventions.md`](code-index/crosscutting/conventions.md)。

## 2. 构建与运行

构建工具：Maven 3.9+ 与 JDK 21（macOS 的 JDK 路径含 `Contents/Home`，跑 mvn 前需设 `JAVA_HOME`）。**非交互 shell 不读 `~/.zshenv`，`which mvn` 可能失败——用绝对路径或单条命令前 export PATH。**

### 后端（Maven，无 wrapper）

```bash
# 快速迭代：跳过慢 IT（surefire 语法坑：每个 pattern 各自带 ! 前缀；
# 写成 '-Dtest=!A,B' 会把 B 当"包含"，B 会单独跑一遍浪费几分钟）
mvn \
  -Dtest='!SshPipelineBackpressureIT,!CrossLayerAndLifecycleIT,!WorkerBackpressureE2EIT,*' test

# 全量（CI / 提交前）
mvn test

# 单测 / 定向 IT
mvn -Dtest='ClassName#method' test

# 带环境变量的测试（推荐）：自动 source env/test.local.env 并 export
#   ./scripts/mvn-test.sh                    # = mvn test
#   ./scripts/mvn-test.sh verify             # = mvn verify（含 IT）
#   ./scripts/mvn-test.sh test -Dtest=SomeIT # 参数原样透传
#   ENV_FILE=env/other.env ./scripts/mvn-test.sh test   # 换 env 文件
# 为什么用脚本而不是直接 export：Maven 本身不认 .env，但 surefire/failsafe
# fork 的 JVM 会继承父进程环境变量，脚本只是把"source + export"这一步固化，
# 避免每次手动 export 漏掉某个变量。

# 打 fatjar（别绕过 mvn 直接 java -jar——jar 不随源码自动更新）
mvn clean package -DskipTests

# ⚠️ 本地起后端必须显式 dev profile（application.yml 默认 prod——裸跑会静默按 prod 起：
# 监听 8080、连共享库 (由 STONE_PLUS_DB_URL 注入)。dev = 8080 + 本地容器库。
# 启动后先看 banner 的 `Profile : dev` 再干活。）
JAVA_HOME=<jdk> PATH=<maven>/bin:$PATH mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

> 前端构建绑在 `prepare-package`（`test` 之后、`package` 之前）：需要 pnpm + node ≥ 20；无 Node 环境用 `-Pskip-frontend` 出纯后端 jar（不含 Web UI）。

### 前端（`stonePlusWeb/`，pnpm）

`pnpm install` / `pnpm dev`（:5173，proxy `/api` → `:8080`）/ `pnpm type-check` / `pnpm lint`（--fix）· `lint:check` / `pnpm test:unit` · `test:coverage` / **`pnpm verify`**（type-check + lint:check + 单测三合一）/ `pnpm build` / `pnpm gen:api`（从 `/v3/api-docs` 重生成 TS 类型，**后端先起再跑**，否则拉到空）/ `pnpm test:e2e`（build + playwright）。

### 接口契约（`stonePlusWeb/src/api/schema.d.ts`）

后端接口一变（增删端点 / 改路径 / 改出入参），**先起后端 → `pnpm gen:api` → 把 `schema.d.ts` 与后端改动同一分支提交**；生成后先看 diff（几乎全是删除 = 拉到空契约，不提交）。`auto-imports.d.ts` / `components.d.ts` 由 unplugin 按源码生成、内容确定，**不用手工改，但必须入库**（缺文件会让 `pnpm build` 的 vue-tsc 直接失败）。细节见 [`frontend/api.md`](code-index/frontend/api.md) 与 `.gitignore` 对应注释。

### 部署（systemd）

unit 模板 [`ops/deploy/stone-plus.service`](ops/deploy/stone-plus.service)：部署根目录 `/data/disk01/soft/stone-plus-workspace`，java 固定 `/data/disk01/soft/jdk/jdk21/bin/java`。配置来自部署方自己的 `conf/prod.env`（**不入库**，含真实库口令与 AES 密钥），unit 用 `EnvironmentFile` 引用、unit 内 0 明文；jar 内已带 `application-prod.yml`（`${STONE_PLUS_*}` 占位），**不外挂 yml**——升级只换 jar，配置与数据不动。

### 启动模式

| 模式 | 何时用 | 访问 |
|---|---|---|
| dev 前后端分离 | 改前端要 HMR | 后端（显式 dev profile）+ `pnpm dev` → `http://localhost:5173/` |
| fatjar | 演示 / 一条命令 | `java -jar target/stone-plus.jar` → `http://localhost:8080/app/` |
| nginx | 生产分离部署 | `pnpm build` → `dist/` + nginx `try_files $uri /index.html` |

后端端点按域分布在各 Controller（类级 `@RequestMapping`）；查某域的端点与契约 → [`code-index/README.md`](code-index/README.md) 路由表 → 对应域文件；免鉴权白名单见 [`auth-user.md`](code-index/backend/auth-user.md)。

## 3. 环境与数据

- 生产必设：`STONE_PLUS_DB_USER` / `STONE_PLUS_DB_PASSWORD` / `STONE_PLUS_AES_KEY`（16 字节 hex；dev/test 走 yml 内置默认）。
- **⚠️ AES key 一旦加密过数据绝不可换**（固定 IV = key，换 key = 全库密文作废）+ 启动期 fail-fast 校验（缺 key / 长度或字符非法 → 直接拒绝启动）→ 完整警告见 [`conventions.md`](code-index/crosscutting/conventions.md) 与 `CryptoUtils` 类注释。
- dev/test 的 MySQL 走**容器化 MySQL `stone-plus-mysql`**（`mysql:8.0`，宿主 3306→容器 3306；Docker / Podman / OrbStack 等任意容器运行时均可）。**开发机通常不装宿主机 MySQL**——连不上先看容器再怀疑代码：`docker ps -a` 看到 Exited 就 `docker start stone-plus-mysql`，别改 connection URL → 操作守则见 [`conventions.md`](code-index/crosscutting/conventions.md)「本地开发环境」。
- **生产库只读排查**：部署方直连生产库排查须自备只读账号，只许 SELECT/SHOW、禁写与 DDL——写路径只属于生产部署。
- Flyway：`src/main/resources/db/migration/`（当前 V1..V40，文件数以目录为准）；改 DDL 必须同步 git，否则别人拉代码起不来。**版本号归先上生产的分支所有**：并行分支合并前改号到「生产已应用最大号+1」（outOfOrder=false，pending 低号迁移会让启动 validation 直接挂）。
- 测试 DB `stone_plus_test`（`@ActiveProfiles("test")`）；test profile 默认关 Worker scheduler / Quartz / 鉴权，按需 `@TestPropertySource` 显式开。
- **测试库 URL 走 `STONE_PLUS_TEST_DB_URL` 占位符**（`application-test.yml`），不是 `STONE_PLUS_DB_URL`——后者是生产变量名，本地 env 文件若带生产值会误连生产库。`scripts/mvn-test.sh` 从 env 文件注入该变量。
- **env/ 目录的两层约定**：`env/*.env.example` 是**通用模板**（只有占位符、无任何机器/环境特有信息，**入库**）；`env/*.local.env` 是**本机实际值**（真实库名/口令/密钥，**不入库**）。新克隆仓库：`cp env/test.env.example env/test.local.env` 后按本机情况改。本仓库只有 `dev.local.env`（本地开发 → `stone_plus`）与 `test.local.env`（本地测试 → `stone_plus_test`）两个实际值文件；**生产相关 env 文件不在开源仓库**（属内网资产）。

## 4. 硬规则 Top-N（违反即返工；细节在 code-index 对应文件）

- **Git 工作流**：`staging` 不直接提交 —— 改动一律在 `feature/*` 或 `fix/*` 分支提交，**优先复用已有分支**（主题对得上且相对 staging 无领先提交时，先 FF 到最新 staging 再在其上提交）；完成后 `--no-ff` 合并回 staging（合并信息带一句话中文描述）；文档/索引同步跟随对应代码分支
- `ssh/core/` **禁止 import 业务包**；业务通过 4 个 SPI 注入 → [`ssh-core.md`](code-index/backend/ssh-core.md)
- **不维护 SSH 连接池**（一任务一连接）；`sshExecutor` 有界队列 + Pipeline 内 Semaphore 双反压**必须配对** → [`ssh-pipeline.md`](code-index/crosscutting/ssh-pipeline.md)
- 凭据走 `CredentialProvider` SPI 现查现解，**AES-128-CBC 存库、绝不缓存明文**；op 的 Config 只传业务参数不传密码
- 乐观锁：`updateById` 前必须同步 `existing.getVersion()`，否则更新被拒
- 无软删除（禁用走 `status`，`DELETE` 真删）；无外键（级联在事务内手工保证，参考 `HostServiceImpl.delete`）
- 自定义 SQL 禁 `${}`（只许 `#{}` / `<bind>`）——SQL 注入入口，没得谈
- `opName` 引用一律走 `op.name()`，不手写字符串字面量
- SSH 测试一律 mock `SshConnection`，**禁连真机**
- WebShell 默认关（`stone-plus.terminal.enabled=false`），开启靠 env/CLI/JVM 属性，**运行期改无效** → [`terminal.md`](code-index/backend/terminal.md)
- 鉴权：Controller 类级 `@RequiresPermission("<资源>:view")`（GUEST 无任何业务权限点 → 等价拒 GUEST）；高敏接口方法级收紧 `@RequiresPermission("<资源>:operate")`（继承链后端已展开，无 ADMIN 特判）→ [`auth-user.md`](code-index/backend/auth-user.md)
- 引用数据（下拉 / 选机抽屉 / id→名映射）**一律走 `GET /options/{type}` 通道**；新域实现 `OptionProvider` SPI，**禁止再建域内 dict/list 轻接口** → [`option.md`](code-index/backend/option.md)
- 前端 API 类型从 `schema.d.ts` 派生，**不手写 DTO**；路由不硬编码 `/app/` 前缀（dev base `/`，prod base `/app/`）
- 时区：后端存 UTC，前端按用户时区渲染；**切换时区不发请求**
- DTO/VO 用 `record`；集合返回 `List.copyOf`；Lombok `provided` 不得漏 getter/setter
- 错误统一 `BusinessException` + `ResultCode`；Controller 不暴露堆栈（`GlobalExceptionHandler` 兜底）

## 5. 文档维护规则（改本文件 / CLAUDE.md / code-index 前必读）

1. **判归属**：项目事实（构建 / 运行 / 硬规则速查）→ 本文件通用区；深度解释 / 链路 / 决策 → 改 code-index **对应主题**的文件（已有主题一律并进去；可为 index 新建主题文件，但不在仓库根目录新增入口类文件），本文件最多留一行指针。
2. **同一事实只写一处正文**：路由表只维护在 `code-index/README.md`；本文件不复制主题索引表，只留入口指针。
3. **工具差异**：某个 agent 工具的行为与通用流程不同（超时 / 沙箱 / 工具语义）→ **只能**写进文末「Agent-Specific Notes」，不得混进通用区。
4. **专属条目固定格式**（缺一不可）：`- **[工具名]** 差异一句话。适用条件 / 典型症状 / 其他工具忽略本条。`
5. 判断不了通用还是专属 → 按通用写（宁可通用，不可误导）；通用区不出现任何工具的行为描述。
6. 迁移 / 删除时，只对某工具有意义的内容移进专属区，不许直接删。

## 6. Agent-Specific Notes

> 只放「某工具行为与通用流程不同」的内容；通用内容放上面，别放这里。

- **[Mavis / MiniMax Code]** 后台任务默认 30min watchdog kill：`run_in_background: true` 启 `mvn spring-boot:run` / `pnpm dev` 等长跑命令必须显式传 `timeout_ms: 21600000`（6h）。症状：启动后准点 30min 全挂、mvn/pnpm 父进程死导致 java/vite 子进程跟着死、输出 "ELIFECYCLE Command failed"——是工具超时，不是应用崩。其他工具忽略本条。
- **[Claude Code]** 入口是 [CLAUDE.md](CLAUDE.md)，其正文只有指向本文件的指针；通用内容一律改本文件，CLAUDE.md 不复制正文。
