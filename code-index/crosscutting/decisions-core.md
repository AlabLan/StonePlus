# 后端设计决策（框架与平台）—「已知 / 重要的为什么」

> **代码位置**：`跨模块决策记录 · 框架 / 平台 / 鉴权 / 任务基础设施`
> **职责**：SSH 框架、Pipeline 反压、任务系统、鉴权、Actuator 与 API 文档暴露策略等关键设计的决策与原因。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 已知 / 重要的"为什么"


---

**更新原则**：新增/迁移/删除文件时，在对应章节补 / 删一行描述，并更新 [`structure-router.md`](../frontend/structure-router.md) 包结构总览（如有变动）。
**不要**在这里写实现细节 — 那是源码 javadoc 的职责。| TCP 预检两阶段按 (ip,port) 去重而非按账号 (2026-09-11) | 传输层可达性是**主机属性**不是账号属性: 653 账号/~180 主机场景下旧路径不可达主机每账号烧 10s JSch 建连; 预检按 (ip,port) 去重后每主机两段式 3s 快筛 + 10s 对齐 connect-timeout 共享结论, 全不可达批量 ~2.6× 提速。**两段式的"绝不比 SSH 先放弃"不变式消除慢建连主机假阴性** (单段 3s 会把 3-10s 才建连成功的慢主机误判不可达)。代价: 单账号单主机任务 13.2s vs 旧 10s 略慢。**opt-in 挂 SPI** (`tcpPrecheck()` 默认 false): systemd 多 unit 并发语义不能被串行化, collecthostinfo 一主机一目标无收益 | `SshTaskPipeline.precheckHosts/probeOnce` + `SshOperation.tcpPrecheck` |

| 决策 | 原因 | 详见 |
|---|---|---|
| **引用数据走统一 options 通道而非城域 dict/list 接口（2026-11-05, SPEC_OPTION_CHANNEL）** | 事故驱动：菜单驱动角色（如 SERVICE_OPERATOR 只持 systemd/process 点）进页面后跨域引用接口（`/host/list`、`/accounts/dict`）403——病根是「每域一个 `*:view` 管所有读」把「域管理员的资产明细读」和「任何人的跨域引用读」捆在同一点。三个备选被否：每域拆 dict 端点族（双接口家族靠记忆维持，必混）；同接口字段投影（接口还在无鉴权时代的划分上）；给角色补 `*:view`（菜单点亮 + 明细越权）。最终承认「引用读是一等能力」：单端点 `GET /options/{type}` + `OptionProvider` SPI + 单权限点 `option:read` 挂 BASE（7 岗位角色经 g 继承自动获得，OPS_READONLY/FULL_OPERATOR 直接 p 行）；投影白名单逐字段显式构造 fail-closed（漏配方向=少显示而非泄露）；新增域 = 实现一个 provider，权限/目录/前端 useOptions 自动就位。老 7 端点全退役；`/host/filter-options` 是 host:view 域内筛选数据不属通道 | [`../backend/option.md`](../backend/option.md) + `OptionProviderRegistry` |
| 不维护 SSH 连接池 | 批处理模式下每主机一次，复用率极低，池化徒增复杂度 | `JschSshConnection` 注释 |
| EXPIRING_WITHIN 仅 resetExpiry 可用 + 信任快照 | 查/校验 op 无临期业务场景 (getExpireTime 基于快照选目标是鸡生蛋, checkSsh 无场景); 过滤依赖 `password_expire_time` 快照, 不特判 expire_pending (chage -d 幂等无害, 多延一次最多过期时间再往后推); 已过期账号救火靠同 host 未过期特权账号代操作, 已过期的 ROOT/SUDO 自身 SSH 上不去是客观限制 (落 FAILED + 分类可见) | `ScheduleTargetResolver.resolveExpiringAccounts` + `ResetExpiryOperation` javadoc |
| **SERVICE_REFERENCED 动态范围不排除 DISABLED 主机账号 (D3, 2026-11-20)** | 服务仍引用该账号即需关注, 主机被标禁用不代表账号密码无关紧要; 与全量检测 `listAllCheckable(null)`(wrapper 强制排除 DISABLED) **有意不同**。实现上 `listServiceReferenced()` = DISTINCT account_id → `listByIds`, 绝不走 `listAllCheckable`; 模式仅 checkSsh 可用 (对称 EXPIRING_WITHIN 仅 resetExpiry)。`ScheduleTargetResolverTest`(委派锁) + `ServiceReferencedAccountIT`(真实数据锁) 双重回归 | `IHostAccountService.listServiceReferenced` + `ScheduleTargetResolver` + `docs/SPEC_SERVICE_REFERENCED_ACCOUNTS.md §2 D3` |
| Pipeline Semaphore 反压 | 防止 `CallerRunsPolicy` 把上层线程拖去同步跑 SSH | `SshTaskPipeline.java` 注释 |
| 不用 Spring Event 做编排 | 违反"事务边界 + 测试可控"原则 | `OpOrchestrationHelper.java` 注释 + memory `stoneplus_no_event_orchestration.md` |
| `ssh.core` 不可依赖 `host.*` | 框架与业务解耦，业务方可任意替换 | `ssh/core/package-info.java` |
| ResultHandler 自带 `@Transactional` | Pipeline 不做事务包裹，单 outcome 独立事务 | `ResultHandler.java` 注释 |
| Task elapse 由 Pipeline 统一算 | 消除"成功走 Operation 内部 elapsed / 失败走 Pipeline elapsed"的口径不一 | `TaskOutcome.java` 注释 |
| per-op item 表替代通用 task_item | 不同 op 字段差异大，通用 JSON 列丧失类型安全与索引能力 | `AccountCheckItem.java` / `HostCollectItem.java` |
| 子项查询下沉到业务 Controller | TaskController 仅管 task 表生命周期；item 查询与业务实体强关联（按 accountId / hostId 反查），放在业务 Controller 更自然 | `AccountOperationController` / `HostOperationController` |
| `command_log` 捆绑在 item 表 | 命令级 I/O 与子项天然 1:N，JSON 列避免独立表 JOIN | `LoggingSshConnection.java` 注释 |
| `/actuator/info` 不放行 AuthFilter 白名单 | 暴露 java/os 技术栈指纹给未登录访问者；AuthFilter 兜底要求登录；AboutView 仅登录态渲染运行时信息卡，未登录 silent 提示 | `AuthFilter.isWhitelisted` + `views/system/AboutView.vue` |
| `/v3/api-docs` + `/swagger-ui` 不放行 AuthFilter 白名单 | 暴露完整 API 契约给未登录访问者；前端 `/system/api-docs` 以 ADMIN 身份内嵌 swagger-ui（swagger-ui-dist 5.32）访问 | `AuthFilter.isWhitelisted` + `views/system/ApiDocsView.vue` |
| actuator info 仅开 java/os 不上插件 | 不引入 `spring-boot-maven-plugin build-info` / `git-commit-id-maven-plugin`；yml 显式启用 java/os contributor + `values` 脱敏防御（password / secret / key 模式），defense-in-depth | `application.yml management.info` |
| `management.info.values` 脱敏仅作用于 `/actuator/info` | `EnvironmentInfoContributor` 范围内的 KV 才会被脱敏；`/actuator/env` / `/actuator/configprops` 当前未 expose，不受此规则保护 | `application.yml management.info.values` |
| 探活复用已有 SSH 连接 | `ProcessPatternMatcher.match` 每次新建连接, 探活要 kill -0 + 身份读取 + 特征匹配三步, 新建连接浪费; 探活全程复用 Pipeline 注入的连接 | `ProcessHealthChecker` javadoc |
| `ssh.shell` 不可依赖业务包 | 与 `ssh.core` 一致——框架与业务解耦，业务方可任意替换；授权 / 审计等横向能力由上层 `terminal` 包通过 `OutputSink` / `SessionClosedListener` 回调注入，本包对审计**完全无感知**（开闭原则）| `ssh/shell/package-info.java` |
| 选 Apache MINA SSHD 而非 JSch (WebShell) | 交互式场景下 MINA 更适合：① PTY 一等公民（`setPtyType/Columns/Lines` 在 `open()` 前声明即生效，JSch `setPtySize` 微妙行为）；② 有 `sendWindowChange` / `sendSignal(UnixSignal)`（Ctrl+C 语义化），JSch 没对应 API；③ 算法现代（OpenSSH 7+ 不必手写 kex 白名单）；④ 免读线程（`channel.setOut/setErr(OutputStream)` 让 MINA IO 线程把远端数据泵进回调，无需为每个会话自建 `while(read())` 阻塞读线程） | `MinaShellSession.java` javadoc |
| WS query token 路径精确 equals 而非 startsWith (2026-09-02) | `extractToken` 必须同时满足：① 命中 WS 升级三头 + ② `WS_TERMINAL_PATH.equals(req.getRequestURI())`。显式列端点而非前缀匹配——未来新增 `/ws/xxx` 端点**默认不走 query token**（安全默认），不会被"路径前缀一不小心扩大化"。**只判 header 不判路径**会把旁路扩大到任意 GET（curl 伪造三头），所以必须双因子 | `AuthFilter.extractToken` 注释 |
| Origin 自实现守卫不用 Spring 默认同源校验 (2026-09-02) | `AbstractHandshakeHandler.isSameOrigin` 对**缺失 Origin 头**的请求（curl / wscat / 服务器直连）直接放行（RFC 6454 字面语义"无 Origin 无从比对"），等于裸奔。**三态守卫**取代：① 白名单空 → 同源校验（scheme/host/port 一致 + null Origin 仍 403）；② 白名单非空 → 只认白名单（hostname 大小写不敏感）；③ null Origin 任何模式都 403。**生产同源部署零配置**（前端打进 jar），反代/CDN 时显式配白名单 | `TerminalWebSocketConfig.originGuard` 注释 |
| 文件下载票据走 auth 包 SPI (2026-09-03, V13) | 浏览器原生下载是顶层导航无法带 header; AuthFilter 对 `/files/download` 精确匹配 + query ticket 分支, 但 auth 依赖 file 包会成环 — 定义 `QueryTicketAuthenticator` 接口 (auth) + file 包实现; 票据无效 401 不回退 header; 60s TTL + 单次使用 (claim 原子消费), 载荷是服务端校验过的值 | `auth/QueryTicketAuthenticator` + `FileDownloadTicketService` |
| 远端命令用 createExecChannel 而非 executeRemoteCommand (2026-09-03) | `executeRemoteCommand` 非零 exit 直接抛 IOException, 无法区分"命令不存在 (127)"与"命令说文件是二进制 (exit 0)" — 文本探测策略依赖该区分; exec 用 open().verify + waitFor(CLOSED, timeout) + getExitStatus | `RemoteFileTransport.exec` |
| 批量探活为何不批量 restart (2026-09-08) | restart 是变更操作, 单次执行 40s+ (Type=notify 服务等就绪探针), 整批重试无收益反增风险; 单条重试/取消/审计粒度有真实价值. 探活是只读幂等, 整批重试零成本, 适合批量. 启动/停止同 restart (一次性动作, `ScheduledTaskServiceImpl` 可调度白名单本就不开放) | `SystemdOperationServiceImpl.submitRestartScheduled` + `ProcessOperationServiceImpl.submitRestartScheduled` 仍走 `submitPerService`/`submitPerProcess` |
| 路径 2 启动脚本自删在首行而非 trap/尾行 (2026-09-10, 真机实证) | 旧设计外层 `trap 'rm -f ...' EXIT` — 外层 fork 完后台子进程后微秒级 echo STARTED 收尾触发 rm, 而内层 `bash -lc` 要 fork→exec→读完 profile 链 (毫秒级) 之后才打开脚本文件 → **rm 几乎必赢**, 内层 "No such file or directory" 启动永远失败; 该 bug 自 v2 heredoc 落地即潜伏 (单测 mock 掉 SshConnection, SSH IT 未覆盖 start 全链路), 首次真实多行启动才暴露. 改为脚本第一行自删 `rm -f -- "$0"`: bash 打开脚本后持 fd, POSIX unlink 不影响后续读取; 不放尾行 — 尾行排在前台长驻业务进程之后**永远执行不到** (进程不退出/`exit`/`exec`/`set -e` 四种短路), 首行是唯一无条件时机; 也不放独立清理请求 — op 的异常/取消/断连等提前退出路径都会让清理缺席, 且脚本 (含启动命令原文) 在 /tmp 多躺 20s+; 事后现场由 commandLog (heredoc 全文) + 调试启动日志承担 | `ProcessStartCommandBuilder.buildPath2` 注释 + `ProcessStopCommandBuilder` (停止链同步执行无此竞态, 未改) |
| 上传前同名预检拆成独立请求 (V13.3, 2026-09-14) | 痛点: 上传是"传完才报同名", 1GB 文件白传一遍. **硬约束: HTTP 无法"发一半 body 停下来问用户"** → 只能拆成 预检请求 (只发文件名) + 上传请求两个往返 (不能用 `Expect: 100-continue` — 它只能拒绝, 不能让用户交互后继续同一请求体). 预检**是优化不是门槛**: 前端拿不到结论 (超时/失败/超 500 个文件) 一律降级为直接上传, 由 `upload` 里那层 exists 预判兜底. **兜底必须保留**: multipart 的 body 在进 Controller 之前就已收完, 所以"预检说无同名 → 浏览器开始传"到"后端 exists 检查"之间存在**等于整个文件传输耗时**的窗口期 (1GB 可能几分钟), 期间别人建同名仍会撞上. 覆盖路径对该窗口期**免疫** (`overwrite=true` 时 `exists()` 因 `&&` 短路根本不执行; 文件被删会新建、被改本就是覆盖语义允许的) | `FileWriteService.precheck/lstatOrNull` + `FileController.uploadPrecheck` + `file/dto/UploadPrecheck*` + 前端 `FileUploadDrawer.vue` / `UploadConflictDialog.vue` |
| exec exit≠0 的失败必须过 classify 关键词表 (2026-09-11, 生产实证) | 密码过期账号: SSH 认证通过但会话被强制改密拦截, `echo OK`/`chage -l` 全 exit=1 + stderr "WARNING: Your password has expired..." — checkSsh/getExpireTime 失败路径硬编码 UNKNOWN 把可运维结论埋掉。修复: `FailureCategory.classifyCommandOutput(stdout, stderr)` + PASSWORD_EXPIRED 补 "password change required" 变体。**规则: 所有"命令执行了但业务失败"分支都走 classify, 不硬编码 UNKNOWN** | `FailureCategory.classifyCommandOutput` + `CheckSshOperation.CheckSshTask` + `GetExpireTimeOperation` |
| 改公共类构造器签名必须连 src/test 一起 grep (2026-09-11) | SshTaskPipeline 构造 2→3 参, 只查了 src/main 调用方; `SshTaskPipelineConfigTypeMismatchTest` 按旧签名调用 → 运行时 NoSuchMethodError (测试类是旧字节码或增量编译未重编), mvn compile 过但 mvn test 挂。修法: 测试里传 `new StonePlusProperties()` 真实对象 (**不能 mock — mock 的 getSsh() 返 null 构造器 NPE**; 网上/其他 AI 给的 stub 方法名可能是虚构的, 以真实字段为准) | `SshTaskPipelineConfigTypeMismatchTest.newPipeline` |
| 死线打穿分支先 isDone 再放弃 (2026-09-11) | collectResults 按 `remaining <= 0` 判定后, 排在后面但**早已完成**的 future 被旧实现直接 cancel + 判"全局超时未开始" — 真实结果丢弃 + ResultHandler 假失败写库污染 `last_check_*`。修复: 先 `isDone()` 用 `getNow` 救回并正常 dispatch; 真没开始的标 `NOT_EXECUTED` (Handler 跳过 last_check_*, item 照写)。任务级超时另加提交侧派生 (`deriveTimeoutSec`), 死线降级安全网 | `SshTaskPipeline.collectResults` + `AccountOperationServiceImpl.deriveTimeoutSec` |
| 改密一切按 accountId 索引, 不按 identityKey (2026-09-17, P0-1) | 批量改密时同主机多目标会选中**同一个** executor (`FallbackChains` cap=1 取首元素), `identityKey = user@ip:port` 必然碰撞 ⇒ 按 identity 索引会漏改 + 把 A 的密码设到 B 身上还报"成功"。resetExpiry 用 identityKey 不炸是因为它**幂等**; 改密不满足该前提。修法: Resolver **override `resolveTargets`** 产出 `ResolvedTarget(executorIdentity, targetId=accountId)` (Pipeline 明确不去重, 正是该 SPI 的设计场景), 密码表/身份表/快照表全部按 accountId | `ChangePasswordTargetResolver.resolveTargets` + `ChangePasswordConfig` |
| 库内密码编辑的审计与业务同事务且不吞异常 (2026-09-17, D18) | `IHostAccountService.updatePassword` 此前是平台唯一的密码变更黑洞 (零审计)。挂 `recordPlatformStored` 时**刻意不 try-catch**: 改密是高风险动作, "改了但没记录"比"没改成"更糟 —— 宁可一起回滚让用户看到报错重试。这与 file/terminal 审计"失败不影响业务"的口径相反, 是有意为之 (那两处审计失败不影响数据正确性, 这里影响的是可追溯性本身) | `HostAccountServiceImpl.updatePassword` + `ChangePasswordLogServiceImpl` |
| 授权从自研扁平 RBAC 切换 jCasbin 企业级权限系统 (2026-11-03, SPEC_PERMISSION_SYSTEM, SPEC §0 决策反转) | 原 Filter+AOP+ThreadLocal 的 4 角色硬编码模型满足不了"可视化动态赋权"需求。选型记录: 借鉴同类企业级权限库语义零行搬代码 (其实现 demo 级: enforce 无 IT 兜底/DDL 带 DROP/表达式不缓存/非布尔静默放行); 模型"去 act 资源即权限点"(resource×action 空洞组合多); 权限点目录 code 注册不入市 (防代码-库漂移, 新功能必然随代码提交); 迁移安全网=双跑期 (legacy 权威+casbin 旁路比对) + 种子矩阵 IT (4 角色×36 点逐点), 全等后删 legacy 通道 — **这类"换芯"改造没有双跑+矩阵 IT 不许上** | `permission/` 包 + `docs/SPEC_PERMISSION_SYSTEM.md`(本地) + `auth-user.md` permission 章节 |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端设计决策（业务域）：[`decisions-domain.md`](decisions-domain.md)
- SSH 框架核心：[`ssh-core.md`](../backend/ssh-core.md)
- 平台基础（common / config / support）：[`platform.md`](../backend/platform.md)
