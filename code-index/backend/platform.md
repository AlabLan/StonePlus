# 平台基础 — `common/` + `config/` + `support/`

> **代码位置**：`io.github.alablan.stoneplus.common` / `.config` / `.support`
> **职责**：通用基类、异常与响应、AES 加密、JSON 工具、Spring 配置（线程池 / MyBatis-Plus / Properties）、跨包共享常量。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 包结构总览

```
io.github.alablan.stoneplus
├── StonePlusApplication.java          # Spring Boot 启动类 + 启动横幅 (printStartupBanner: 分组打印 运行/数据源/安全开关/运行时/入口; 走 System.out 不进 logback)
├── common/                            # 通用基础：基类 / 异常 / 响应 / 工具 + SystemController（公共特性探测）
│   └── controller/SystemController.java # - GET /system/features 免鉴权端点（WebShell 开关探测，AuthFilter 白名单）
├── config/                            # Spring 配置（线程池 / MyBatis-Plus / Properties / MVC / 共享 SshClient 单例）
├── auth/                              # 鉴权基础设施（SPEC §3 用户系统 / RBAC）
│   ├── AuthFilter.java                #   - OncePerRequestFilter: 解析 Bearer token, 401 直接写 JSON; WS 握手 query token + 文件下载 query ticket 两个收敛分支
│   ├── QueryTicketAuthenticator.java  #   - query 票据认证 SPI (auth 定义接口, file 包实现; 浏览器原生下载无法带 header)
│   ├── SecurityContext.java           #   - ThreadLocal<CurrentUser>, 必须 finally 清
│   ├── CurrentUser.java               #   - 当前用户 record (userId/username/role/token/sessionId)
│   ├── RequiresRole.java              #   - @RequiresRole({role...}) OR 语义; 标在类或方法
│   ├── RoleEnforcer.java              #   - @Aspect @Around 拦截 @RequiresRole (类级 + 方法级)
│   ├── PasswordEncoder.java           #   - BCrypt (strength=10) 包装 spring-security-crypto
│   ├── TokenGenerator.java            #   - SecureRandom.nextBytes(32) → 64 字符 hex
│   ├── ClientInfoExtractor.java       #   - X-Forwarded-For 优先 → X-Real-IP → RemoteAddr + UA 截断
│   ├── UserAgentParser.java           #   - hutool UserAgentUtil → device/browser/os
│   ├── OperatorUtils.java             #   - 当前操作者统一取值 (SecurityContext → username, 无上下文兜底 system)
│   └── exception/                     #   - UnauthorizedException / ForbiddenException (extends BusinessException)
├── ssh/                               # SSH 框架层（核心 + 交互式终端）
│   ├── controller/                    #   - DEMO 同步执行入口
│   ├── core/                          #   - 框架核心抽象 + SPI（不可依赖 host.*；请求-响应语义）
│   └── shell/                         #   - 交互式 Shell 子包（与 core 平级；双向字节流语义；[`ssh-shell.md`](ssh-shell.md)；不可依赖业务包）
├── terminal/                          # WebShell 业务包（v0.4 交互式终端；[`terminal.md`](terminal.md)）
│   ├── TerminalWebSocketConfig.java   #   - /ws/terminal 端点 + Origin 守卫三态（白名单空/非空/null）
│   ├── TerminalWebSocketHandler.java  #   - 协议适配（Binary=入站字节 / Text=resize 控制帧）
│   ├── ShellSessionManager.java       #   - 终端会话登记 + 配额 + idle reaper + 停机收尾（@DisposableBean）
│   ├── TerminalSessionStartupCleaner.java # - 启动时清理"幽灵"进行中会话（kill -9 兜底，ApplicationRunner；故意不加 @ConditionalOnProperty）
│   ├── TerminalAccessService.java     #   - 开通前访问校验（host 存在 / 账号归属本机 / host 非 DISABLED）
│   ├── AuthHandshakeInterceptor.java  #   - WS 握手拦截 GUEST（直接放 terminal/ 顶层，无 auth/ 子目录）
│   ├── ManagedSession.java            #   - 会话包装（外部状态查询：state / identity / stats）
│   ├── OpenRequest.java               #   - 开锁请求 record（hostId/accountId/clientIp）
│   ├── ShellSessionListener.java      #   - 会话观察者接口（3 个 default 空方法 onOpened/onCommand/onClosed）
│   ├── MinaErrorClassifier.java        #   - MINA 错误分类（区分 connect/auth/io/runtime）
│   ├── input/                         #   - 入站管道: InputFilter + AnsiEscapeFilter + LineAccumulator + CommandExtractor
│   ├── redact/                       #   - 脱敏责任链: CommandRedactor (接口) + RedactionChain + 4 Redactor (sshpass/-p/--password/UrlCredential)
│   ├── audit/                         #   - 审计: AuditShellSessionListener + TerminalAuditService
│   ├── entity/                        #   - TerminalSession (BaseEntity) + TerminalSessionCommand (CreateOnlyBaseEntity)
│   └── mapper/                        #   - MyBatis-Plus Mapper
├── file/                              # 远端文件管理业务包 (SPEC_FILE_MANAGEMENT, V13: 单主机交互语义, 全部同步端点; V13.5 起含 sudo 高权限通道)
│   ├── controller/FileController.java #   - /files/* 15 个端点 (scope/list/preview/download-ticket/download/upload-precheck/upload/content/mkdir/rename/copy/move/chmod/delete-preview/delete); 类级 @RequiresRole 拒 GUEST; list/preview/content 支持 elevated (高权限), requireSudo() 按账号类型兜底拦截 (30_125)
│   ├── transport/                     #   - RemoteFileTransport (MINA SFTP 富客户端, 与 SshConnection 平级不继承; execBytes 二进制安全 exec + stdin 支持 + parseMd5 共用解析) + Factory + StreamingUploadWriter 接口边界 + MultipartStreamingUploadWriter (严格流式复制实现)
│   ├── elevated/                      #   - V13.5 sudo 高权限通道: SudoCommands (纯命令字面量: 前缀/readlinkF/readPrefix/md5/mimeEncoding/listDir/statPath/overwriteFrom) + SudoSession (执行 + 失败分类 30_125/126/127) + SudoSessionFactory (唯一提权闸门) + ElevatedListing (find -printf NUL 解析) + ElevatedLister (空输出歧义消解)
│   ├── io/                            #   - V13.5 通道抽象: FileIo (canonical/stat/md5/readPrefix/mimeEncoding/overwrite) + SftpFileIo (普通通道, 对齐 v1 行为) + SudoFileIo (高权限: 临时目录 + root 侧重定向覆盖) + FileIoFactory (选通道 + 二层兜底) + RemoteFileStat (两通道共同出参)
│   ├── detect/                        #   - TextDetector (TEXT/BINARY/UNKNOWN 三态探测: file --mime-encoding → 降级 NUL/可打印率 → UNKNOWN; V13.5 起吃 FileIo, 两条通道共用一套判定)
│   ├── service/                       #   - FileScopeResolver + PathGuard (guard 普通 / guardElevated 高权限 readlink -f, 黑名单共用) + CanonicalPathRef + FileBrowserService (list 双通道 + preview) + FileWriteService + FileDeleteService + FileErrorTranslator + PosixPermissions + FileDownloadTicketService(+Authenticator)
│   ├── audit/                         #   - FileOperation 枚举 (12 值: LIST/DOWNLOAD/UPLOAD/PRECHECK/PREVIEW/EDIT_SAVE/MKDIR/RENAME/COPY/MOVE/CHMOD/DELETE, 写 file_operation_log.operation 列) + FileOperationLog (CreateOnlyBaseEntity, V13; V17 加 elevated 列) + FileAuditService (旁路, LIST 也记, record 三层重载带 conflictCount / elevated) + FileOperationLogMapper
│   └── dto/                           #   - FileScope (含 accountType, sudoCapable() 为高权限唯一判据) /ScopeKind/TextKind/FileEntry/FileListResponse/FileScopeResponse/PreviewResponse/Save*(含 elevated)/Mkdir/Rename/CopyMove/Chmod/Delete*(Preview/Execute/Item/Failure/Result)/DownloadTicket*/UploadResult/UploadPrecheck* (Request/Item/Response) (record)
├── host/                              # 业务包：主机 + 账号 + 运维 op
│   ├── controller/                    #   - REST API
│   ├── service/                       #   - 业务服务接口 + helper + impl/
│   ├── ops/                           #   - 公共基类 (AccountSshConfig / AbstractAccountTargetResolver / ItemWriter)
│   ├── ops/<name>/                    #   - 每个 SshOperation 独立目录（4 类 SPI + 可选辅助类）
│   ├── entity/                        #   - 实体 / 枚举
│   ├── mapper/                        #   - MyBatis-Plus Mapper + HostBucketSql (三张桶图的 CASE 档位表达式, 工作台聚合与列表筛选共用一份)
│   └── dto/                           #   - Request / VO（按子域分子包: host/ account/ accountlabel/ operation/ importtask/）
├── support/                           # 跨层工具（命令常量等，非业务也非框架核心；含测试支撑 CannedCommands + ItemTableConstants + RemoteFailureKeywords 远端失败关键词判定）
├── process/                           # 进程纳管业务包 (SPEC_PROCESS_MANAGEMENT, v2: 探活 + 服务标签 + op 子项表)
│   ├── controller/                    #   - /process/* REST API (CRUD + test-patterns + confirm-bind + match-patterns + labels + health-check + op-items) + /process-label/* (服务标签 CRUD)
│   ├── service/                       #   - 业务 Service 接口 + impl (纳管 Service + 标签 Service + 操作 Service)
│   ├── service/internal/              #   - 内部 helper: ProcessPatternMatcher (SSH 跑匹配) + ProcessHealthChecker (探活) + ProcStartTime + ProcessCandidate record
│   ├── command/                       #   - 命令字面量集中位置: ProcessMatchCommandBuilder + ProcessStartCommandBuilder + ProcessStopCommandBuilder
│   ├── entity/                        #   - ProcessManaged + 6 态枚举 + ProcessLabel/ProcessLabelRelation + ProcessOpItem
│   ├── mapper/                        #   - ProcessManagedMapper + ProcessLabelMapper/RelationMapper + ProcessOpItemMapper
│   ├── ops/                           #   - 异步 op: start/stop/restart/healthcheck + ProcessOpItemWriter
│   │   ├── ProcessOpItemWriter.java   #     - TaskItemWriter: processStart/Stop/Restart 写 process_op_item (v2)
│   │   ├── start/ProcessStartSupport.java #   - start 阶段共享逻辑 (start + restart 共用, v2 后 start op 只剩状态校验 + 委托)
│   │   └── <op>/                       #     - 每个 op 4 件套 Config/Operation/TargetResolver/ResultHandler (start 实际 5 件套, +ProcessStartSupport)
│   └── dto/                           #   - Request/VO/Candidate/HealthCheck (ProcessManaged* + ProcessLabel* + TestPatterns* + ProcessCandidateVO)
├── user/                              # 用户系统 / RBAC 业务包 (SPEC §1-§8)
│   ├── controller/
│   │   ├── AuthController.java        #   - /auth/* (register/login/logout/me/profile/password)
│   │   └── AdminUserController.java   #   - /admin/users/* + /admin/sessions/* + /admin/login-logs/*
│   ├── service/
│   │   ├── IUserService.java + impl/  #   - 注册/登录/审批/改密/改 profile/改 role/改 user (BCrypt + 踢 session)
│   │   ├── IUserSessionService.java + impl/  # - 活跃会话; AuthFilter 主入口 findActiveByToken
│   │   ├── IUserLoginLogService.java + impl/  # - 登录审计, REQUIRES_NEW 防 outer rollback 吞日志
│   │   └── UserBootstrap.java         #   - ApplicationRunner 种子 admin (@Profile("!test"))
│   ├── entity/                        #   - User / UserSession / UserLoginLog + 4 enum
│   ├── mapper/                        #   - UserMapper / UserSessionMapper (selectByTokenWithUser + kickAllByUserId) / UserLoginLogMapper
│   └── dto/                           #   - auth/ (5 Request/Response record) + admin/ (4 Request/PageQuery record) + vo/ (3 VO record)
├── schedule/                          # 用户自定义定时任务 (Quartz 闹钟 → task 链路)
│   ├── controller/                    #   - /scheduled-tasks/* 调度管理 REST API
│   ├── service/                       #   - 管理 Service + 触发 Service + 目标解析 + Quartz 同步
│   ├── job/                           #   - ScheduledTaskTriggerJob (@DisallowConcurrentExecution)
│   ├── config/                        #   - ScheduleConstants + ScheduleBootstrapRunner
│   ├── entity/ / mapper/ / dto/       #   - ScheduledTask (BaseEntity) + TargetFilter 五态 (ALL/SPECIFY/LABEL/EXPIRING_WITHIN/SERVICE_REFERENCED)
└── task/                              # 通用异步任务系统
    ├── controller/                    #   - /tasks/* REST API
    ├── service/                       #   - 提交 / 查询 / 重试 / 取消
    ├── worker/                        #   - GenericTaskWorker + 反压判定器
    ├── entity/                        #   - Task / AccountCheckItem / HostCollectItem (per-op item 实际分散在各业务包, 见 process/systemd)
    ├── mapper/ / dto/ / enums/
└── systemd/                           # systemd 服务纳管业务包 (V10, 与 process/ 平行 — 权威真相源纳管)
    ├── controller/                    #   - SystemdServiceController (/systemd/*: CRUD + start/stop/restart + status-sync + discover-units + op-items + labels)
    ├── service/                       #   - ISystemdService + impl (CRUD + 标签 + 探测写库) + ISystemdOperationService + impl (定时提交, 镜像 ProcessOperationService)
    ├── service/internal/              #   - SystemdCommands (命令构建 + 解析 + 状态映射 + unit 名校验) + SystemdProber (探测 + discoverUnits) + SystemdUnitSnapshot (record)
    ├── entity/                        #   - SystemdService (BaseEntity, 17 业务字段 + 4 索引) + SystemdOpItem + SystemdLabelRelation + SystemdServiceState (**7 态**含 AUTO_RESTARTING + UNTRACKED) + SystemdEntryMode (EXISTING/TO_INSTALL) + SystemdChangeCode (30 值变更原因枚举)
    ├── mapper/                        #   - SystemdServiceMapper (含工作台聚合 SQL) + SystemdOpItemMapper + SystemdLabelRelationMapper
    ├── dto/                           #   - SystemdServiceCreateRequest/UpdateRequest/VO + SystemdUnitDiscoverRequest + SystemdUnitEntry (record)
    └── ops/                           #   - 4 个 op: start/stop/restart 共享 SystemdActionTask + SystemdOpSupport (执行骨架+门禁) + SystemdOpItemWriter; statussync 独立 SystemdStatusSyncTask (纯探测无变更); 每 op 4 件套 Config/Operation/TargetResolver/ResultHandler
└── workbench/                         # 工作台聚合统计 (GET /workbench/overview, 五域总体)
    ├── controller/                    #   - WorkbenchController
    ├── service/                       #   - IWorkbenchService + impl (组装五域分布: host/account/process/systemd/task)
    └── dto/                           #   - WorkbenchOverviewVO (host/account/process/systemd/task 五段)
├── distribution/                      # 文件分发业务包 (SPEC_FILE_DISTRIBUTION, V22-V24; **与通用 task 系统完全解耦** — 四个不碰: ssh/core / task/ / BackpressureDecider / TaskItemWriter SPI)
│   ├── controller/                    #   - FileDistController (/file-dist/* 十端点: template/import/tasks/{taskId}/preflight/rows/submit/rows/{itemId}/cancel/DELETE; 类级 @RequiresRole 拒 GUEST; cancel 已 @Deprecated 前端不暴露)
│   ├── service/                       #   - FileDistImportService (Excel 解析+静态校验) + FileDistPreflightService (远端事实预检, 投 sshExecutor) + FileDistExecuteService (执行 harness + 双信号量准入) + FileDistRowExecutor (单行状态机) + FileDistRunContext (任务级上下文)
│   ├── worker/                        #   - FileDistWorker (mini worker: poll PENDING → CAS claim → 派发 distLauncherExecutor) + FileDistStartupCleaner (崩溃恢复: RUNNING→PENDING)
│   ├── entity/ / enums/ / mapper/ / dto/ #   - FileDistTask + FileDistItem + 8 个枚举 (TaskStatus/ItemStatus/Stage/ErrorCategory/SrcLocation/SrcType/ExistPolicy/PreflightStatus) + 注解 SQL Mapper + VO records
│   └── support/                       #   - FileDistTemplate (Excel 模板契约常量) + FileDistPaths (平台标记命名族) + DistCommandLog (行命令日志收集器)
```

## `common/` — 通用基础

| 文件                                             | 作用                                                                                                                                                                                                                                                   |
| ---------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `common/base/BaseEntity.java`                  | CRUD 实体基类（id / version / 6 审计字段），MyBatis-Plus 乐观锁靠 `version`                                                                                                                                                                                         |
| `common/base/CreateOnlyBaseEntity.java`        | 仅 insert 实体基类（id + create_time），无 update_time — `task` / `host_label_relation` / 账号导入任务等用                                                                                                                                                            |
| `common/base/PageQuery.java`                   | 分页请求封装（current/size/orderBy/asc → MyBatis-Plus Page）；**orderBy 是客户端可控字符串且会被分页拦截器原样拼进 ORDER BY（PaginationInnerInterceptor → new Column(raw)）→ 紧凑构造器字符归一化兜底（2026-10-27: 只放行 [A-Za-z0-9_.] ≤64 字符, 其余置 null 回默认排序, 不报错）；语义级白名单在各 service（首例: process page 仅认 uptime）。该参数绑定在全部列表接口**                                                                                                                                                                                                             |
| `common/base/PageResult.java`                  | 分页响应封装（records / total / pages）                                                                                                                                                                                                                      |
| `common/base/AuditFillHandler.java`            | MyBatis-Plus 元对象处理器：自动填充 BaseEntity 的 create_by / update_by（取 `OperatorUtils.currentUsername()`）; 由 `MyBatisPlusConfig` 注册                                                                                                                           |
| `common/constants/DemoConstants.java`          | DEMO 阶段常量（如 `DEMO_OPERATOR = "system"`）                                                                                                                                                                                                              |
| `common/enums/LabelMatchMode.java`             | 标签多选筛选语义开关 (2026-09-09): ALL=同时含全部 (交集, 空集短路) / ANY=含任一 (并集); 四个列表分页 (host/account/process/systemd) 共用 — host/account 默认 ANY 兼容历史 OR, process/systemd 默认 ALL                                                                                         |
| `common/exception/BusinessException.java`      | 业务异常（携带 ResultCode）                                                                                                                                                                                                                                  |
| `common/exception/GlobalExceptionHandler.java` | Controller 全局异常兜底，**不暴露堆栈**给客户端；multipart 上传超限 `MaxUploadSizeExceededException` → `FILE_TOO_LARGE` (30_119) 友好码 (warn 级, 不掉 `[系统异常]`)                                                                                                                |
| `common/handler/UtcInstantTypeHandler.java`    | MyBatis-Plus Instant ↔ MySQL DATETIME（UTC）                                                                                                                                                                                                           |
| `common/response/Result.java`                  | 统一响应包装 `{ code, message, data }`                                                                                                                                                                                                                     |
| `common/response/ResultCode.java`              | 业务返回码枚举                                                                                                                                                                                                                                              |
| `common/util/CryptoUtils.java`                 | AES-128-CBC 加解密（主机密码）。**⚠️ 固定 IV（= key 前 16 字节），不是随机 IV** → 换 key 会让 key 与 IV 同时错位，库里全部 `password` 密文一次性作废（`BadPaddingException` / `AES decrypt failed`）；key 一旦参与加密就不可变更（dev 别用 `openssl rand -hex 16` 生成）。详见该类注释                                    |
| `common/util/JsonUtils.java`                   | Jackson 封装（统一 ObjectMapper 配置）                                                                                                                                                                                                                       |
| `common/util/LabelNameUtils.java`              | 标签名规范化（host_label / account_label / process_label 三套标签体系共用）：trim + 全小写（Locale.ROOT）                                                                                                                                                                  |
| `common/util/ImportCellUtils.java`             | **Excel 导入多值列拆分共享工具（2026-10-13, 账号/服务导入共用）**：`splitMultiValue` 半全角分号 `[;；]` 分隔 → 每段 `strip()`（非 trim, 覆盖 U+3000/NBSP）→ 空段过滤、中间空格保留；替代 ProcessImportServiceImpl 里的同名私有方法（同一语义 ≥2 文件提共享惯例）                                                                                                                                                       |
| `common/util/LabelColors.java`                 | **标签随机颜色生成（2026-10-13, 从 ProcessLabelServiceImpl 提取共享）**：固定饱和度/亮度随机色相 `#RRGGBB`（防过暗过灰接近白的"看不见"色），host/account/process 三套标签体系可共用                                                                                                                                                                             |
| `common/util/ShellQuote.java`                  | **POSIX 单引号引用**（供文件管理拼远端命令）：整体包单引号 + 内部 `'` → `'\''`，杜绝 shell 注入; 与 `SystemdCommands` 的「字符集校验后直拼」是两条不同的防御路径                                                                                                                                          |
| `common/controller/SystemController.java`      | **公共特性探测端点**（`@Tag(name="系统公共")`）：`GET /system/features` 免鉴权（白名单），读取 `StonePlusProperties.Terminal.enabled` 及 `Terminal.Limits`（`max-sessions-per-user` / `max-sessions`）等启动期绑定快照返回特性开关 Map（终端页据此展示真实并发上限，不写死数字）（`LinkedHashMap` 保字段顺序），用于前端登录前/后"功能是否启用"预判（WebShell 关闭时菜单置灰 + 新建会话提示）；**不依赖任何 WebShell bean**（即便 WebShell 关闭本端点也正常响应） |

## `config/` — Spring 配置

| 文件                                | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| --------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `config/StonePlusProperties.java` | `@ConfigurationProperties("stone-plus.*")` 强类型配置（`Ssh`(**connectTimeout=15s** 2026-09-11 新增，2026-10-30 10s→15s + threadPool) / `Crypto`(aesKey/rsa*) / `Task`(worker) / `File`([`file.md`](file.md) 十二项) / **`FileDist`([`distribution.md`](distribution.md) 文件分发十三项)** / `Schedule` / `Auth`(seedAdmin) 块 / **WebShell terminal 块（**`enabled` 默认 `false`**（生产部署需 `STONE_PLUS_TERMINAL_ENABLED=true` 或 `--stone-plus.terminal.enabled=true` 显式开启）/ connectTimeout / sendTimeLimitMs / sendBufferSizeLimit / allowedOrigins / pty / limits）**） |
| `config/PropertiesConfig.java`    | 启用 `@ConfigurationProperties` 扫描                                                                                                                                                                                                                                                                                                                                                                                                            |
| `config/MyBatisPlusConfig.java`   | 注册 `AuditFillHandler`（自动填审计字段）+ 分页插件                                                                                                                                                                                                                                                                                                                                                                                                        |
| `config/ThreadPoolConfig.java`    | **六个线程池**：`sshExecutor` / `importExecutor` / `taskWorkerExecutor` + **`shellExecutor`**（WebShell 异步建连专用，独立池不复用 sshExecutor——长会话会吃光批处理 permit；core=4/max=16/queue=50/AbortPolicy）+ **`distExecutor`**（文件分发传输池，SPEC §1.2：**绝不复用 sshExecutor**——分发行长 30min 会把 checkSsh 653 台挤到排队；节流职责在双信号量不在队列，故队列只吸收 release 后线程收尾的微小窗口，**不用 CallerRunsPolicy**（行若 CallerRuns 到 worker 线程 = 该线程同步传 3GB），零队列时 AbortPolicy 让它炸得显眼；**禁虚拟线程化**——MINA 2.13.2 全阻塞等待 = synchronized+wait，JDK21 钉死载体）+ **`distLauncherExecutor`**（分发协调者池——每个被 worker 认领的任务占一条线程专职喂行/等终态/汇总，@Scheduled 调度线程不能陪几小时的任务干等，也不得占 distExecutor 传输槽位纯等待）；全部有界队列。**2026-09-11: sshExecutor core/max 30/200 → 100/100**（JDK 池"队列不满不扩线程"→实际并发=core；配合 TCP 预检 + 按 ip 轮转，653 账号最坏 ~1min；core-size 同时是账号 op 派生 timeout_sec 的并发参数）                                                                                         |
| `config/SshClientConfig.java`     | **进程级共享 `SshClient` 单例**（Apache MINA SSHD `setUpDefaultClient` + `AcceptAllServerKeyVerifier`；**V13 起与 terminal 开关解耦**，挂独立 `stone-plus.ssh.enabled`（默认 true，false 时依赖方启动失败=显式失败；**该开关只存在于本类的 `@ConditionalOnProperty` 注解上, `StonePlusProperties.Ssh` 内部类并没有 `enabled` 字段** — 改此开关不要去 properties 类里找绑定）——文件管理与 WebShell 共用，`destroyMethod=stop` 容器关闭统一释放；原 `ShellSshClientConfig`（挂在 terminal.enabled 下）已删除，见 SPEC_FILE_MANAGEMENT §1.4）     |
| `config/WebMvcConfig.java`        | SPA fallback（嵌套 `SpaFallbackController`：`/app/**` → forward `index.html`，与后端 `/host`、`/accounts` 等路径隔开）+ dev-only CORS（vite dev 5173 → 8080 跨域）；springdoc 配置在 `application.yml`（原 Knife4j 4.5 不兼容 Spring 6.2 已废弃）                                                                                                                                                                                                                           |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 鉴权与用户系统：[`auth-user.md`](auth-user.md)
- SSH 框架核心：[`ssh-core.md`](ssh-core.md)
- 异步任务与定时调度：[`task-schedule.md`](task-schedule.md)
- 全局配置与约定速查：[`conventions.md`](../crosscutting/conventions.md)
