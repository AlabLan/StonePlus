# WebShell 交互式终端 — `terminal/`

> **代码位置**：`io.github.alablan.stoneplus.terminal`
> **职责**：WebSocket + MINA SSHD ChannelShell 的交互式终端；硬开关 `stone-plus.terminal.enabled` 默认 **false**。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `terminal/` — WebShell 业务包（v0.4 交互式终端）

> **核心设计**: 三层架构——`ssh.shell`（双向字节流基础设施）→ `terminal`（业务编排 + 鉴权/审计/配额）→ 前端 xterm.js。**审计失败不影响终端可用性**（旁路 try-catch 隔离）；**kill -9 后审计完整性靠 `TerminalSessionStartupCleaner` 启动清理兜底**。  
> **WS 端点认证链**: `AuthFilter` 解析 token（header 优先 / WS 升级 + 路径精确匹配走 query）→ `originGuard`（白名单三态）→ `AuthHandshakeInterceptor`（GUEST 拒）→ `TerminalWebSocketHandler` 异步建 SSH → `ShellSessionManager` 登记 + 配额。  
> **单实例假设**: 多实例部署时 `TerminalSessionStartupCleaner` 会误清其它实例活会话（无 `app_instance_id` 归属），本项目明确单实例；未来多实例需先引入实例归属再启用。

### Controller（WebSocket 端点 + 子路径）

> REST 没新增 Controller——终端是 WS 协议（`/ws/terminal`），没有 REST 接口。

| 文件                                       | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ---------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `terminal/TerminalWebSocketConfig.java`  | **`/ws/terminal` 端点注册**（`@Configuration @EnableWebSocket @ConditionalOnProperty(terminal.enabled)`）；interceptor 顺序: originGuard → authHandshakeInterceptor（来源不合规的连鉴权都不必走）；`ENDPOINT = AuthFilter.WS_TERMINAL_PATH`（**单源引用 auth 包的常量，防两端点漂移**）；`ServletServerContainerFactoryBean` 设 `maxBinaryMessageBufferSize=512KB` / `maxTextMessageBufferSize=64KB`；**originGuard 白名单按 Origin 字符串精确匹配、不做 DNS 归一 — `localhost` ≠ `127.0.0.1`**（2026-11-10 实测: dev 用 `http://127.0.0.1:5173` 打开前端被 403，浏览器侧 1006 → 前端只能落 UNKNOWN 兜底文案；dev 白名单在 `application-dev.yml`，两个都放）。另注意 **dev 前后端分离时同源校验必然失败**（Origin 端口 5173 vs Tomcat 看到的 8080），白名单为空走同源模式 = dev 直接连不上，必须显式配 allowed-origins                                                                                                                                                                          |
| `terminal/TerminalWebSocketHandler.java` | **协议适配层**（`AbstractWebSocketHandler`）：入站 Binary=用户输入原始字节→`shell.write`+审计管道（**零编解码**）；入站 Text=`{"type":"resize","cols":..,"rows":..}` JSON 控制帧；出站 Binary=远端输出；出站 Text=`{"type":"started","sessionId":..}` / `{"type":"error",..}` 状态帧；**建连异步**：丢进 `shellExecutor` 避免 WS 握手线程挂等 SSH；**双重 `ws.isOpen()` 兜底**：manager.open 返回后查一次，登记 `sessionsByWsId` / `extractorsByWsId` 后再查一次（防建连期间浏览器已关导致幽灵 ACTIVE 会话）；`ConcurrentWebSocketSessionDecorator` 出站背压（sendTimeLimitMs=10s / sendBufferSizeLimit=1MB，TERMINATE 策略超限按 BACKPRESSURE 收尾） |
| `terminal/AuthHandshakeInterceptor.java` | **握手授权**（`HandshakeInterceptor`，`@ConditionalOnProperty`）：从 `SecurityContext.get()` 取 user（时序依赖：WS 握手仍在 AuthFilter filter 链内，ThreadLocal 尚未 finally clear）→ GUEST 拒（PENDING_APPROVAL 用户被 AuthFilter 降级为 GUEST 放行，但 `@RequiresRole` AOP 切不到 WS 生命周期方法，**必须在此显式挡住**——真实漏洞点）→ 写入 `WebSocketSession.attributes` 供 Handler 取用                                                                                                                                                                                                          |

### Service（业务编排）

| 文件                                            | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| --------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `terminal/ShellSessionManager.java`           | **会话登记 + 配额 + 生命周期**（`@Component @ConditionalOnProperty`，`implements DisposableBean`）：全局 `Semaphore(maxSessions)` permit + 单用户限按 `sessions.values().stream().filter(user).count()` 算（**TOCTOU 风险，多线程并发同用户可能漏 1-2 个，审计能看出数量偏差，业务上可接受**）；`open()` **先注册 onClosed listener → `sessions.put` → `shell.start()` → 查 `state.isActive()` 才 dispatchOpened**（防远端受限账号 `/bin/false` 立即退出时 race：listener 摘除在 put 之前空跑，put 把已关闭会话重登记成僵尸，永久占配额，reaper 收不掉——`close` 幂等不重复回调）；`reapExpiredSessions` `@Scheduled(fixedDelay=60s)` 扫 idle-timeout=30m / max-lifetime=4h；`@PreDestroy destroy()` 遍历 `close(SERVER_SHUTDOWN)` |
| `terminal/TerminalAccessService.java`         | **开通前访问校验**（`@Service @ConditionalOnProperty`，被 Handler 同条件引用）：查 host 存在 + 状态非 DISABLED + 账号存在 + `account.hostId == hostId`（**归属校验不能省**：防拿 A 主机的 hostId 配 B 主机的 accountId 越权开 shell）；返回 `OpenRequest` 快照（hostIp/sshPort/username/clientIp，**审计字段扁平**——不传实体，避免实体后续被并发更新影响审计"建立那一刻的值"）                                                                                                                                                                                                                                                                                                                       |
| `terminal/TerminalSessionStartupCleaner.java` | **启动清理幽灵**（`@Component implements ApplicationRunner`，**故意不加 @ConditionalOnProperty**——注释 line 31-33 解释：清的是历史崩溃遗留，与"当前功能是否启用"解耦；曾开启后置 enabled=false 也要清）：`LambdaUpdateWrapper` 一次 SQL 补 `endReason=SERVER_CRASH` + `TIMESTAMPDIFF(SECOND, started_at, ended_at) * 1000` 计算 duration_ms（避免 Java 端拉全表）；**判据"启动时刻为界"**&#x800C;非固定阈值——进程存活期 idle reaper + max-lifetime 保证不存在超长进行中会话，因此"启动前已存在 + ended_at IS NULL"必然是上次崩溃遗留                                                                                                                                                                                      |
| `terminal/ShellSessionListener.java`          | **Observer 接口**：3 个 default 空方法（`onOpened` / `onCommand` / `onClosed`），与 `SshOperation.resultHandler()` 返回 null 表示可选同口径；Manager 侧已做异常隔离，实现方仍应自行兜底——"审计失败影响终端可用性"是主次颠倒                                                                                                                                                                                                                                                                                                                                                                                                                                      |

| `terminal/ManagedSession.java` | **会话包装**：把一个 `ShellSession` 与其审计/配额上下文绑成一条登记记录，对外只暴露查询口（`state()` / `identity()` / `stats()`），供 Manager 做配额统计与 `TerminalAuditService` 取字段（`getSessionId()` / `getStartedAtMillis()` / `getCommandCount()`）；**审计补记路径依赖 `getStartedAtMillis()`**（CONNECT_FAILED 时 recordOpened 未落库，用它而非 now 回填 started_at，防 started_at 晚于 ended_at） |  
| `terminal/MinaErrorClassifier.java` | **MINA 异常分类器**：把 SSH 建连/认证/IO 各阶段抛出的异常归类为 connect / auth / io / runtime 四类，供 Handler 生成面向用户的失败文案（不暴露 SSH 术语）与审计分类 |

### input/ — 入站命令提取管道（Pipes and Filters）

> 原始字节流 → 剥 ANSI → 按行切 → 脱敏 → 审计回调。**数据流和审计管道解耦**——失败隔离。

| 文件                                     | 作用                                                                                                                                                                                                                                                                                                                                  |
| -------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `terminal/input/InputFilter.java`      | `@FunctionalInterface`，**有状态**：ANSI 转义序列可跨 WebSocket 帧（半截 `ESC[2J` 上一帧、另一半下一帧），**实现类每会话独立实例**，不做 Spring 单例                                                                                                                                                                                                                          |
| `terminal/input/AnsiEscapeFilter.java` | **4 状态机**（GROUND/ESC/CSI/OSC，跨帧保持）：剥离 `ESC[...` `ESC]...\a` 序列；只处理常见三类（CSI/OSC/单字符 ESC），**冷门序列（DCS/APC）误留无伤大雅**——"宁可漏删不可误记"（误删中文行 = 数据丢失，漏删转义 = 审计多几字节 ANSI）                                                                                                                                                                        |
| `terminal/input/LineAccumulator.java`  | **字节级累积 + UTF-8 字符级退格**：`b & 0xFF` 强转无符号（**实测 bug**：原版 `b >= 0x20` 把 0x80-0xFF 当成控制字节丢弃，中文行整段从审计中消失）；退格按字符而非字节回退（`(buf[keep] & 0xC0) == 0x80` 剥续字节）；CRLF 归一（`justFlushed` 标记把紧随 CR 的 LF 识别为尾巴）；Ctrl+C/ETX / Ctrl+U/NAK 清空当前行（被掐掉的半截命令用户没真正执行，不产生审计）；`>= 0x20`/TAB 进 line，其余 `< 0x20` 控制字节不记但**已由 Handler 透传给远端**                    |
| `terminal/input/CommandExtractor.java` | **管道组装者**（每会话独立实例，持有跨行 `expectPassword` 状态）：`feed()` → ansiFilter → accumulator → `onLine` 回调；`onLine` 判 `expectPassword` 为 true 整体替换为 `******`（**sudo -S 模式**：密码从 stdin 读，独立下一行输入，无需正则猜）；`expectPassword = command.startsWith("sudo ") && command.contains(" -S")`（宽松匹配：false positive 代价小——下一条命令误脱敏；false negative 代价大——明文密码进审计表） |

### redact/ — 脱敏责任链（Chain of Responsibility）

> **全量应用**而非首命中即止：一条命令可能同时 `sshpass -p s1 ... mysql -u root -ps2`，首命中即止会让 s2 明文进审计表。

| 文件                                            | 作用                                                                                                                                                                                           |
| --------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `terminal/redact/CommandRedactor.java`        | `@FunctionalInterface` 节点：返回非 null = 命中（脱敏后命令），null = 不适用（交给下一个）；常量 `MASK = "******"`（长度刻意与常见密码量级接近，不泄露密码长度）                                                                                 |
| `terminal/redact/RedactionChain.java`         | **装配入口**（`@Component`）：Spring 注入 `List<CommandRedactor>`，遍历整链每节点基于上一节点结果继续变换；`RedactResult(text, redacted)` record（text 永非 null；redacted=true 表示发生过替换）；**单例无状态**，跨行状态由 `CommandExtractor` 持有 |
| `terminal/redact/SshpassRedactor.java`        | `sshpass -p <密码>` 专用：`\bsshpass\s+-p\s+(\S+)`                                                                                                                                                |
| `terminal/redact/OptionPasswordRedactor.java` | 通用选项式密码：`--password=xxx` / `--password xxx` / `-pxxx`（mysql 风格无空格）/ `-p xxx`（有空格）；**已知误伤**：`ssh -p 2222`（端口）被抹成 `-p ******`——刻意接受（端口被抹只影响审计可读性，密码漏抹是安全事故，方向不对称）                              |
| `terminal/redact/UrlCredentialRedactor.java`  | URL 内嵌凭据：`curl -u user:pass`（保留用户名抹密码）/ `https://user:pass@host`（同上）；**未来待补** `-a` 家族（redis-cli 等）注释说"逐步加"                                                                                   |

### audit/ — 审计落库（Observer 落地端）

> 审计是旁路能力，**任何异常（DB 抖动 / 表锁）只允许丢审计记录，不允许影响终端会话**——Manager 侧异常隔离，这里再兜一层让"审计失败"在本类日志有据可查。

| 文件                                              | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| ----------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `terminal/audit/AuditShellSessionListener.java` | **Observer 桥接**（`@Component @ConditionalOnProperty` 同条件链，`implements ShellSessionListener`）：`onOpened/onCommand/onClosed` 三个回调整体 try-catch 调 `auditService`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| `terminal/audit/TerminalAuditService.java`      | **持久化**（`@Service @ConditionalOnProperty` 同条件链）：`recordOpened` 写 `terminal_session`（BaseEntity；`ended_at=NULL` 表示进行中；`setId(ms.getSessionId())` 显式用会话 id 作主键 1:1 同源）；`recordCommand` 写 `terminal_session_command`（CreateOnlyBaseEntity；含 `seq` 会话内第几条从 1 / `elapsed_ms` 偏移 / `command` 文本 / `redacted` 0/1）；`recordClosed` 回填终态——`selectById` 找不到时走**补记路径**（CONNECT_FAILED 时 `recordOpened` 未落库），**用 `ms.getStartedAtMillis()` 而非 `Instant.now()`**（防 started_at 比 ended_at 晚、duration_ms 与 started/ended 自相矛盾）；`truncate` 按 `min(maxCommandBytes, COMMAND_COLUMN_BYTES=65535)` 取预算 + 字符边界回退（`(bytes[end] & 0xC0) == 0x80` 剥 UTF-8 续字节），后缀 `…(truncated)` 14 字节 |

### Entity / Mapper / Migration

| 类型        | 文件                                                  | 关键字段 / 作用                                                                                                                                                                                                                                                       |
| --------- | --------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Entity    | `terminal/entity/TerminalSession.java`              | BaseEntity（id / version / 6 审计字段 / 乐观锁）；字段: userId/username(冗余快照)/userRole(快照)/clientIp/hostId/hostIp(冗余)/sshPort/hostAccountId(可空，账号删了)/sshUsername(冗余)/startedAt/endedAt(`null`=进行中，单一事实源)/durationMs/commandCount/endReason(`CloseReason.name()`，`null`=进行中) |
| Entity    | `terminal/entity/TerminalSessionCommand.java`       | CreateOnlyBaseEntity（id + create_time，无 update_time——insert-only）；字段: sessionId/seq(`int` 会话内第几条从 1)/elapsedMs/command(`varchar(4000)`，已脱敏超 4KB 截断，`null`=空行)/redacted(`tinyint(1)` 0=原文 1=已脱敏)                                                                 |
| Mapper    | `terminal/mapper/TerminalSessionMapper.java`        | BaseMapper CRUD；无自定义 SQL                                                                                                                                                                                                                                        |
| Mapper    | `terminal/mapper/TerminalSessionCommandMapper.java` | BaseMapper CRUD；无自定义 SQL                                                                                                                                                                                                                                        |
| Migration | `resources/db/migration/V12__terminal_session.sql`  | Flyway V12：建 `terminal_session`（idx_user_time / idx_host_time / idx_running/`ended_at` 查进行中 / idx_started）+ `terminal_session_command`（uk_session_seq 唯一约束）；MySQL 5.7.8+；只记命令不记输出/录像（量不可控 + ANSI 转义脱离终端看是乱码）；用户/主机信息冗余快照（改名/删除后历史仍可还原现场）                          |

### 资源回收 / 兜底（多道防线）

| 触发                           | 路径                                                                                                                                       | 备注                |
| ---------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------- | ----------------- |
| 用户正常关闭                       | `ws.close()` → `afterConnectionClosed` → `shell.close(CLIENT_CLOSE)`                                                                     | 最常见               |
| 浏览器崩溃 / 强杀 / 网络断             | TCP FIN → Tomcat 感知 → `afterConnectionClosed`                                                                                            | 数秒内               |
| 网络黑洞 / 蓝屏（TCP 都没 FIN）        | **idle reaper 30m 兜底**                                                                                                                   | @Scheduled 60s 周期 |
| 远端 shell 退出（`exit` / Ctrl+D） | MINA `addCloseFutureListener` → `close(REMOTE_EOF)`                                                                                      | 自动                |
| 应用正常停机                       | `DisposableBean.destroy()` → 遍历 `close(SERVER_SHUTDOWN)` + Spring `setWaitForTasksToCompleteOnShutdown(true)` 30s                        | @PreDestroy 路径    |
| **kill -9 / 断电 / 硬崩溃**       | **进程死、内核自动 close fd**（TCP 远端检测断开）；**审计完整性靠 `TerminalSessionStartupCleaner` 下次启动清理** `terminal_session.ended_at IS NULL` 补 `SERVER_CRASH` | 见 [`terminal.md`](terminal.md)          |
| `cat` 大文件 / 浏览器跟不上           | `ConcurrentWebSocketSessionDecorator` 缓冲堆积超限 → `SessionLimitExceededException` → `close(BACKPRESSURE)`                                   | 出站背压              |
| 单用户超 10 / 全局超 50             | `tryAcquire` permit 失败 / `count >= maxSessionsPerUser` → `BusinessException`                                                             | 直接拒，不关已有；上限取 `application.yml` 的 `limits.max-sessions-per-user`（现配 10），前端经 `GET /system/features` 的 `terminalMaxSessionsPerUser` 取同一值展示 |

### 9 个 `@ConditionalOnProperty` 同开关（启用统一收口）

> **`stone-plus.terminal.enabled` = false 时** 整条 webshell 链路从 Spring 容器消失，无 NIO 线程池、无 WS 端点、无 SSH 凭据查询——运维"关停功能"是优雅的，**不是启动崩溃**。

| Bean                                                                 | 条件注解                                    | 说明                                                                                    |
| -------------------------------------------------------------------- | --------------------------------------- | ------------------------------------------------------------------------------------- |
| ~~`ShellSshClientConfig` (SshClient 单例)~~ → `config/SshClientConfig` | ❌ 改挂 `stone-plus.ssh.enabled` (默认 true) | V13 起 SshClient 与 terminal 开关解耦 (文件管理共用); terminal 链路的其余 8 个 bean 仍挂 terminal.enabled |
| `ShellSessionFactory`                                                | ✅                                       | 注入 SshClient；不创建则下游全断                                                                 |
| `ShellSessionManager`                                                | ✅                                       | 注入 Factory；全局 Semaphore + reaper                                                      |
| `TerminalWebSocketHandler`                                           | ✅                                       | 注入 Manager                                                                            |
| `TerminalWebSocketConfig`                                            | ✅                                       | 注册 `/ws/terminal` 端点 + 容器参数                                                           |
| `AuthHandshakeInterceptor`                                           | ✅                                       | WS 握手授权（仅被 WS Config 引用）                                                              |
| `TerminalAccessService`                                              | ✅                                       | 仅被 Handler 引用                                                                         |
| `TerminalAuditService`                                               | ✅                                       | 仅被 AuditShellSessionListener 引用                                                       |
| `AuditShellSessionListener`                                          | ✅                                       | 注入 AuditService                                                                       |
| `TerminalSessionStartupCleaner`                                      | **❌ 故意不加**                              | 注释 line 31-33：清的是历史崩溃遗留，与"当前功能是否启用"解耦；曾开启后置 enabled=false 也要清                         |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- ssh/shell 非交互命令会话：[`ssh-shell.md`](ssh-shell.md)
- 远端文件管理：[`file.md`](file.md)
- 全局配置与约定速查：[`conventions.md`](../crosscutting/conventions.md)
