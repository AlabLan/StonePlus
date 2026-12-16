# 全局配置与约定速查

> **代码位置**：`跨模块约定`
> **职责**：线程池参数、安全开关、时区、Result 约定、前后端通用设计约定。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 配置 & 约定速查

> 详细配置见 `src/main/resources/application.yml`，不在此处复述。

- **配置前缀**：`stone-plus.*`（强类型见 `StonePlusProperties.java`）
- **技术栈基线 / 降级陷阱**：JDK 21（`--enable-preview`，records/pattern matching/virtual thread 在用，降级即编译失败）/ Spring Boot 3.5（Jakarta EE 10，`javax.*` 全失效）/ MyBatis-Plus 3.5.9（适配 Boot 3.x）；SSH/SFTP = MINA SSHD 2.13.2 + JSch 0.1.55（仅 `JschSshConnection` 老通道，别在它上面加功能）；**knife4j 4.5 不兼容 Spring 6.2 已被换成 springdoc 2.7**——别改回 `/doc.html`。**已移除依赖**（别没事引回来）：minio / aliyun-oss / nacos / mail / redisson / redis / caffeine / mapstruct-plus / logstash-logback-encoder（声明后全仓无引用，2026-12-15 移除；真要接 ELK JSON 日志再按 logback 版本选 8.x+ 重引）；Sa-Token 与 Spring Security 从未引入（Filter + AOP + ThreadLocal 方案替代）。依赖以 `pom.xml` 为准
- **必备环境变量**（生产）：`STONE_PLUS_DB_USER` / `STONE_PLUS_DB_PASSWORD` / `STONE_PLUS_AES_KEY`
- **⚠️ `STONE_PLUS_AES_KEY` 不可变更**：主机密码 AES-128-CBC + 固定 IV(=key)，换 key = 库里全部密文作废。dev 若不设则回落 `application-dev.yml` 内置默认（与 env 是**两把不同 key**，来回切会让已加密数据批量失效，典型症状「重启后某账号密码解不开、重存一次又好了」）。排查先看启动 banner 的 `AES Key` 行（注明是 `env:` 还是 `default(...)`；该 banner 走 `System.out`，不在 `logs/*.log` 里）。详见 `CryptoUtils` 类注释
- **⚠️ AES key 启动期 fail-fast**（`config/CryptoKeyValidator`，`@PostConstruct` 于容器 refresh 期间）：密钥缺失/长度非 32 hex/含非 hex 字符 → **直接拒绝启动**，不等到第一次加解密才报 `AES encrypt failed`（那报错看不出是"没配 key"，且用户可能已经建了主机账号才发现）。校验口径与 `CryptoUtils.hexToBytes` 一致（同样 trim、同样拒绝非 hex），避免"校验过了但一加密就炸"。dev/test profile 各有内置默认密钥，不受影响；只有"没配密钥的生产部署"被拦。
- **API 文档**：springdoc-openapi 2.7（**不是 `/doc.html`**）；`/swagger-ui.html` 与 `/v3/api-docs` **不放行 AuthFilter**（防 API 契约泄露给未登录访问者），前端 `/system/api-docs` 路由内嵌 swagger-ui（ADMIN / POWER_USER）访问；开发者跑 `pnpm gen:api` 需带 `Authorization: Bearer <token>`
- **SSH 批处理配置**（`stone-plus.ssh.*`，2026-09-11）：`connect-timeout`（**15s**，2026-10-30 由 10s 调升——慢建连主机握手 10~15s 抖动贴线误判 CONNECT_TIMEOUT；JschSshConnection 消费——TCP connect + socket 读双重职责；static 写一次模式）/ `thread-pool.core-size`（**200**，2026-11-19 由 100 调升——947 目标探活全量 ~50s，扩并发减批数；JDK 池语义实际并发=core；同时是账号 op 派生timeout_sec 的并发参数，改大后账号任务死线自动缩短、有 300s 下限兜底，探活走默认 5min 不受影响）/ `max-size`（200，core/max 必须一起改；test profile 同步 200，但 `SshPipelineBackpressureIT` 用 `@TestPropertySource` 局部降回 100 — 其全部 target 打单个 in-JVM sshd，200 并发打穿认证管线致假红；反压契约由 queue-capacity 决定与 core 无关）/ `queue-capacity`（1000）/ `keep-alive-seconds`（60）；**2026-11-19**: +`result-dispatch.core-size`（**32**，独立 `resultDispatchExecutor` 供 `parallelResultDispatch` op 并行写库；受 prod DB max-active=100 约束留余量；queue-capacity=2000 ≥ 单 task outcome 数）/ `queue-capacity`（2000）；**2026-10-09**: +`stuck-dump-enabled`（**默认 true**，StuckThreadDiagnostics 消费——死线 dump 卡死线程栈；纯旁路观测不参与超时判定，日志吵可置 false）
- **WebShell 配置**（`stone-plus.terminal.*`，[`terminal.md`](../backend/terminal.md)）：`enabled`（**默认 `false`**——生产需 `STONE_PLUS_TERMINAL_ENABLED=true` 或 `--stone-plus.terminal.enabled=true` 显式开启；整链路 9 个 bean 同条件开关）/ `connect-timeout` (默认 15s) / `send-time-limit-ms` (10s) + `send-buffer-size-limit` (1MB) 出站背压 / `pty.{term,columns,lines}` (xterm-256color/120/32) / `limits.{max-sessions=50, max-sessions-per-user=10, idle-timeout=30m, max-lifetime=4h, max-command-bytes=4096}`（**代码默认 3，`application.yml` 配 10** — 实际生效值以后端为准，前端经 `GET /system/features` 的 `terminalMaxSessionsPerUser` 取同一值，不写死数字） / `allowed-origins`（**留空=同源校验**；**生产同源部署零配置**——白名单空走 `isSameOrigin(scheme/host/port)` + null Origin 仍 403；反代/CDN/独立前端域部署时显式配前端完整 `scheme://host:port`，host 大小写不敏感；dev 走 `application-dev.yml` 配 `http://localhost:5173`）；`reap-interval-ms` (60s, idle reaper 周期)
- **文件管理配置**（`stone-plus.file.*`，[`file.md`](../backend/file.md)）：max-edit-bytes 1MB / max-preview-bytes 5MB / max-upload-bytes 3GiB / list-entry-limit 2000 / delete-max-items 5000 / delete-scan-time-limit 10s / delete-preview-items 200 / **copy-move-max-entries 2000 (复制/移动的源目录条目上限, 超限拒绝并引导走终端) / copy-move-timeout 10m (远端 cp/mv 执行超时)** / download-ticket-ttl 60s / probe-timeout 10s / connect-timeout 15s / remote-encoding UTF-8；**multipart 三件套必须配套**（`spring.servlet.multipart.max-file-size=3GB` + `max-request-size=3221225472B` + `server.tomcat.max-swallow-size=3GB`，否则 413 或 Tomcat 静默丢 body 表现为"成功"；**multipart 路径必须在 `spring.servlet` 下 — 曾错写 `server.servlet.multipart` 被静默忽略, 3GB 从未生效一直按默认 10MB 拒绝, 2026-09-06 才发现**）；`MaxUploadSizeExceededException` 已映射 FILE_TOO_LARGE (30_119)
- **文件分发配置**（`stone-plus.file-dist.*`，[`distribution.md`](../backend/distribution.md)）：scheduler-enabled(默认 true, **test profile 必须关** — 防多 context 抢任务, 对齐 task.worker.scheduler-enabled) / thread-pool-size(20, **= 全局并发上限**) / queue-capacity(20, **只是时序缓冲不是节流器** — 零队列时 AbortPolicy 让它炸得显眼) / launcher-pool-size(4, = 同时执行的任务数, 每任务占一条协调线程) / max-rows(100, 超出整个文件拒绝提示拆任务) / max-file-bytes(3GiB, 预检期 stat 拦截) / source-host-concurrency(8, 每任务内单源主机并发上限) / local-pack-concurrency(4, 本机 tar 管道上限防 20 路并行 IO 尖峰) / row-timeout(30min) / pack-timeout(10min) / task-timeout(4h) / progress-interval(2s) + progress-min-bytes(8MB, **双阈值**进度回写) / worker-poll-interval-ms(1000)
- **鉴权开关**：`stone-plus.auth.filter-enabled` (默认 true) / `stone-plus.auth.rbac-enabled` (默认 true); 测试 yml 两个都设为 false 跳过鉴权, RBAC IT 显式 `@TestPropertySource` 打开
- **鉴权接入步骤**（RBAC 部署到现有 Controller 时）: ① 类级 `@RequiresPermission("<资源>:view")` 拒 GUEST（GUEST 无任何业务权限点）; ② 高敏接口方法级收紧 `@RequiresPermission("<资源>:operate")`; ③ 权限点目录由 casbin 策略装载（`@Order(0)` 启动校验），详见 [`auth-user.md`](../backend/auth-user.md)
- **时区**：DB 存 UTC（Jackson Instant + `UtcInstantTypeHandler`），前端按用户时区展示
- **数据源超时/校验语义**（`spring.datasource.*`，2026-10-09，**prod/dev/test 三环境字面必须一致**）：URL 含 `socketTimeout=15000&connectTimeout=10000` + druid 段 `max-wait=15000` / `keep-alive=true` / `keep-alive-between-time-millis=120000` / `time-between-eviction-runs-millis=60000` / `test-while-idle=true` / `test-on-borrow=false` / `test-on-return=false`。**为什么必须统一**：本地复现不了线上问题=白查（2026-10-09 探活撞 300s 死线事故就是 dev/test 与 prod 校验语义不一致导致长期无人察觉）。**IP / 库名 / 容量参数（initial-size·min-idle·max-active）刻意各环境不同，不要"顺手对齐"**：① 语义参数决定代码走哪条路径，容量参数只决定"最多能借几条"，同步容量换不来任何行为一致性；② test JVM 里 3 种不同 `@TestPropertySource` + 默认类 = **4 个独立 Spring context = 4 个 Druid 池**，本地MySQL `max_connections=151` 而 `4×100=400` 必然 Too many connections（现状 4×20=80，`Max_used_connections=69` 佐证多池并存真实发生）。**四个易踩的机制**（均为Druid 1.2.24 / Connector-J 8.0.33 源码实证）：① `socketTimeout` 是**网络读空闲超时**不是语句时长上限（计时器被任何到达字节重置），`socketTimeout` 设在 auth 之前故握手/ping/池 validationQuery 都受它约束，但**只管读不管写**；② `keepAliveBetweenTimeMillis` **必须 > `timeBetweenEvictionRunsMillis`**，否则 `DruidDataSource.init()` 直接抛 SQLException 起不来（源码 L546-547硬校验），故这两个不随后续调整漂移；③ 三个 testXxx 是 **if/else 二选一不叠加**（`getConnectionDirect` L1190-1238）：`test-on-borrow=true` 会**整个跳过** `test-while-idle` 分支；④ `validation-query-timeout` **配了也无效**——Connector/J 的 COM_PING 分支（`StatementImpl` 遇 `/* ping */` 直接 `doPingInstead()`）绕过 statement 计时器。排查连接池卡死必须把**获取连接的每一步**都列全（取连接等 `pollLast`/借出后校验 `testConnectionInternal`/归还前重置），只盯 `max-wait` 会漏掉真凶（本次真凶正是"借出后校验"）
- **软删除**：无 — 禁用走 `status`，真删走 `DELETE` + 事务内手工级联
- **乐观锁**：`BaseEntity.version` 字段；Controller → Service 时务必同步 `existing.getVersion()` 到入参 entity（否则 `updateById` 会触发乐观锁失败）
- **审计字段**：`AuditFillHandler` 自动填 create_by / update_by — 取当前登录用户 `OperatorUtils.currentUsername()`（SecurityContext → username; Quartz/Worker 线程等无登录上下文兜底 `"system"`）
- **鉴权分层** (SPEC §3)：`AuthFilter` (OncePerRequestFilter, parse token + 401) → `SecurityContext` (ThreadLocal) → Controller; Controller 类级/方法级 `@RequiresPermission` → 权限点校验（方法级覆盖类级）; 403 响应 data 携带当前用户身份供前端引导
- **种子 admin**：`UserBootstrap` (`@Component @Profile("!test")`) 启动三分支: ①已有 `r:ADMIN` g 绑定 → 跳过 (幂等); ②无绑定但 user 表已有同名种子用户 (**老库升级路径** — 只补 g 绑定, 绝不 INSERT, 否则撞 `uk_username` 启动失败, 2026-11-05 prod 事故复盘); ③全新库 → 生成 24 字符 SecureRandom Base64 密码 + BCrypt + 落 user 表 + g 绑定 + `logs/.admin-password` (chmod 600) + `log.warn` banner; admin 自助改密成功后 `UserService.changePassword` 联动删 `.admin-password`
- **登录审计**：`user_login_log` 记所有登录尝试 (含失败原因 USER_NOT_FOUND / PASSWORD_INCORRECT / USER_LOCKED); `UserLoginLogService.logFailure/logSuccess` 用 `@Transactional(REQUIRES_NEW)` 防止 `UserService.login` outer rollback 吞日志
- **Actuator**：`/actuator/health` 公开（K8s 探针）；`/actuator/info` 需登录（防 java/os 技术栈指纹）；`management.info.java/os` 显式启用 + `values` 脱敏防御（password/secret/key 模式）；不启用 build/git contributor（无 maven 插件）

## 通用设计逻辑（关键约定）

### 时区（后端 UTC / 前端本地渲染）

- DB 与 API 始终 UTC ISO（`2026-07-15T03:14:25.123Z`）
- 渲染统一走 `formatUtc(iso, settings.timezone)`；表单提交时本地时间用 `toUtcIso(localStr, tz)` 反向转 UTC
- 用户切换时区**不发请求**，只改视图（store 持久化到 localStorage `stone-plus:settings`）
- 详见 `utils/datetime.ts` + `stores/settings.ts` + `constants/timezones.ts`

### HTTP / Result 解包

- axios 拦截器自动解 `Result<T>`：code === 0 时把 `result.data` 提升到 `response.data`，调用方拿到的就是 `T`
- 错误统一 reject `AppError`（**不自动 toast** — 业务方用 `useErrorHandler` 展示，避免同一错误重复弹）；流式 / Blob 下载跳过解包
- 所有请求自动加 `X-Operator` header — 值来自 `operatorResolver`（`main.ts` 注入 `useAuthStore().currentUser?.username`，未登录兜底 `system`；`getOperator()` 兼容层保留 localStorage 兜底但已无 demo-user 写死）
- 详见 `utils/request.ts`

### 类型派生（不写漂移 DTO）

- 后端 VO 改了 → `pnpm gen:api` 重新生成 `api/schema.d.ts`
- 业务代码用 `type XxxVO = R<components['schemas']['XxxVO']>`（`R<T>` 把 optional 强制必填对齐后端实际行为）
- 定制类型例外（2026-09-01 清理后剩余）: springdoc 误漏字段 → `& { 字段 }` 补（`QuickAccountCreateRequest.sshPort` / `ScheduledTaskCreateRequest.enabled`）; 显式 null 语义 → `Omit<schema,'f'> & { f?: T | null }` 补（Register/UpdateProfile/UpdateUser 的 phone）; 整体手写保留（`TargetFilter` ids=null / `AuthUser` email·phone 可空 / workbench 投影层）

### 异步 op → 任务中心

- 所有运维 op（collect / checkSsh / expireTime / resetExpiry / processStart / processStop / processRestart / processHealthCheck）Controller **同步**返回 `TaskVO`（PENDING 任务），前端 `router.push('/task/:id')`
- `TaskDetailView` 自动轮询；子项表格按 op 类别差异化渲染列（账号类: IP/用户名/端口/结果摘要；采集类: IP/结果摘要/错误；**进程类: 进程信息 + 结果**）；点「详情」打开 `ItemDetailDrawer` 抽屉（拉单条 item 详情含 commandLog + resultData + 起止时间）；cancel 仅 PENDING/RUNNING；retry 仅 FAILED，跳转走 `router.push` 不硬编码 base
- 后端 opName（`collectHostInfo` / `checkSsh` / `getExpireTime` / `resetExpiry` / `processStart` / `processStop` / `processRestart` / `processHealthCheck` / `systemdStart` / `systemdStop` / `systemdRestart` / `systemdStatusSync` …）通过 `utils/operationLabel.ts` → `formatOperationName()` 转中文；未知值回退原文
- 详见 `composables/useTaskPolling.ts` + `views/task/TaskDetailView.vue` + `views/task/ItemDetailDrawer.vue` + `api/task.ts`

### 三段式 URL（运维 op）

- single / batch / all 三种入口；Controller 路径形如 `/host/{id}/collect-info` (单) + `/host/collect-info/batch` (批) + `/host/collect-info/all` (全)
- 前端四个 op 页面（Collect/Check/Expire/ResetExpiry）共用同一套模板：radio 切 scope → 选目标 → 提交 → 跳任务详情
- P1 阶段将抽象为 `OperationScopePanel` + `constants/operations.ts` 元数据以进一步抽象新 op（待后续 PR，本索引仅记录现状）

### P0 设计 Token 与 Element Plus 覆盖

- `styles/tokens.scss` 在 `:root` 定义 `--sp-*` 变量（品牌色、文字层级、间距、圆角、字体）。
- 同一文件覆盖 `--el-color-primary` 等核心 Element Plus 变量（无全量重编译），让 Element Plus 默认组件跟品牌主色一致。
- 各页面尽量复用 `styles/index.scss` 的 `.page-body / .filter-bar / .pagination / .muted` 等通用样式，不重复写硬编码 px。

### 双部署形态

- dev：vite proxy 把 `/api/**` 转发到 `:8080`（rewrite 去掉 `/api` 前缀，**当前后端实际路径无 `/api`**）+ `/actuator/**` 原样透传（dev 下 `/actuator/info`、`/actuator/health` 不走 SPA fallback）
- prod：base 切到 `/app/`，由后端 `SpaFallbackController` 接管 SPA fallback（单 jar）；或独立 nginx 配 `try_files $uri /index.html`
- 路由跳转**用 `route.path` 不要硬编码 base** — `routes.ts` 的 path 不含 `/app/`，由 `createWebHistory` 的 base 统一注入

## 本地开发环境（MySQL 容器化，dev/test）

- dev (`stone_plus`) 与 test (`stone_plus_test`) 的 MySQL 走 **容器化 MySQL `stone-plus-mysql`**（`mysql:8.0`，宿主 3306→容器 3306；Docker / Podman / OrbStack 等任意容器运行时均可），**开发机通常不装宿主机 MySQL**——连不上先看容器再怀疑代码：`docker ps -a` 看到 Exited 就 `docker start stone-plus-mysql`，别改 connection URL。
- 容器与 compose 建议统一挂在一个目录下（如 `~/docker-apps/`，各服务一个子目录）；**密码不写在文档里**——查 compose 文件或 `docker exec stone-plus-mysql env`。
- **操作约定**：改 dev/test 库一律 `docker exec -it stone-plus-mysql mysql -uroot -p'<密码>' stone_plus`（用容器内客户端，不用宿主机 JDBC）；破坏性操作（清 migration 历史 / DROP / repair checksum）也走容器，或把 SQL 放 compose 同级 `init/` 目录让容器启动时执行。
- 3306 被占：`lsof -i :3306` 看到的**通常是另一个容器**（开发机无宿主 MySQL），`docker ps` 分辨是不是 stone-plus-mysql 自己。
- dev profile 开 Flyway `repair-on-migrate=true`（防改表后 checksum 不匹配拒启动），**生产不开**；改完 DDL 同步 git——新版本号不进库 = 别人拉代码起不来。

---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 平台基础（common / config / support）：[`platform.md`](../backend/platform.md)
- 异步任务与定时调度：[`task-schedule.md`](../backend/task-schedule.md)
- 前端 API 客户端：[`api.md`](../frontend/api.md)
