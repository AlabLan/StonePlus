# 后端测试 — 领域与链路测试

> **代码位置**：`src/test/java/.../`（`schedule/` / `e2e/` / `auth/` / `task/` / `host/` / `process/` / `file/`）
> **职责**：调度、E2E 业务链路、鉴权与 RBAC、Task 反压、Host / 进程纳管、测试基础设施与文件管理测试。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### 调度（`schedule/`，unit + IT + E2E 混居）

| 文件                                             | 作用                                                                                                                                            |
| ---------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| `schedule/TargetFilterTest.java`               | record 反序列化兼容 + 四态构造校验（unit）                                                                                                                  |
| `schedule/ScheduleTargetResolverTest.java`     | 4 种 targetFilter 解析逻辑（unit）                                                                                                                   |
| `schedule/ScheduledTaskControllerIT.java`      | `/scheduled-tasks/*` API                                                                                                                      |
| `schedule/ScheduleTriggerServiceIT.java`       | 触发链路 + skip-if-running + 空集 SKIPPED; **2026-09-08 加 `healthCheckBatchSingleTaskMultiItems`: 3 个同主机 ACTIVE 进程 → 1 task totalCount=3 (锁定批量行为)** |
| `schedule/ScheduleTriggerSkipIfRunningIT.java` | skip-if-running 防重入独立验证                                                                                                                       |
| `schedule/ScheduleSyncReconcileIT.java`        | 业务表 ↔ Quartz 同步（MySQL GET_LOCK）                                                                                                               |
| `schedule/ScheduledTaskCrudIT.java`            | 调度 CRUD + reschedule                                                                                                                          |
| `schedule/ScheduledTaskE2EIT.java`             | 调度端到端（创建 → 触发 → 执行）                                                                                                                           |
| `schedule/TaskServiceScheduledIT.java`         | 定时专用 TaskService 入口                                                                                                                           |

### E2E 业务链路（`e2e/`）

| 文件                                   | 作用                                                |
| ------------------------------------ | ------------------------------------------------- |
| `e2e/CheckOperationE2EIT.java`       | SSH 登录校验端到端（建账号 → op 提交 → Worker → ResultHandler） |
| `e2e/AccountLastCheckTaskE2EIT.java` | last-check-task 反查链路                              |
| `e2e/OpOrchestrationHelperIT.java`   | 业务编排 helper fan-out（取代 Spring Event）              |
| `e2e/PostAccountOpsE2EIT.java`       | 账号新建/改密后 fan-out 链路                               |
| `e2e/TaskCancelE2EIT.java`           | 任务取消链路                                            |

### 鉴权 + RBAC（`auth/` + `it/auth/` + `it/user/`）

| 文件                                     | 作用                                                             |
| -------------------------------------- | -------------------------------------------------------------- |
| `auth/PasswordEncoderTest.java`        | BCrypt encode/matches                                          |
| `auth/RoleEnforcerTest.java`           | AOP 拦截 + 类/方法级注解覆盖                                             |
| `auth/TokenGeneratorTest.java`         | SecureRandom 64 字符 hex                                         |
| `auth/UserAgentParserTest.java`        | UA 解析（device/browser/os）                                       |
| `it/auth/AuthFilterIT.java`            | AuthFilter 白名单 + 401 + token 解析（MockMvc）                       |
| `it/user/AuthControllerIT.java`        | `/auth/*` API                                                  |
| `it/user/AdminUserControllerIT.java`   | `/admin/users/*` + `/admin/sessions/*` + `/admin/login-logs/*` |
| `it/user/AccountControllerRbacIT.java` | 主机/账号 Controller RBAC 矩阵                                       |

### Task 反压 / 跨层（`task/`）

| 文件                                         | 作用                       |
| ------------------------------------------ | ------------------------ |
| `task/worker/BackpressureDeciderTest.java` | 反压判定纯函数                  |
| `task/CrossLayerAndLifecycleIT.java`       | task 跨层生命周期（30s+，快速期跳过）  |
| `task/WorkerBackpressureE2EIT.java`        | Worker 反压端到端（30s+，快速期跳过） |

### Host 子包测试（`host/`）

| 文件                                                                | 作用                                                                                                                                                                             |
| ----------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `host/dto/account/AccountCheckLogVOTest.java`                     | CheckLogVO 字段扁平化（unit）                                                                                                                                                         |
| `host/controller/AccountOperationControllerExpireIT.java`         | `/accounts/{id}/check-expire` Controller                                                                                                                                       |
| `host/controller/HostOperationControllerCollectIT.java`           | `/host/{id}/collect-info` Controller                                                                                                                                           |
| `host/ops/getexpiretime/AccountExpireTimeTargetResolverTest.java` | 目标解析（unit）                                                                                                                                                                     |
| `host/ops/getexpiretime/GetExpireTimeOperationWiringIT.java`      | op bean 注册 + config type 校验                                                                                                                                                    |
| `host/ops/getexpiretime/GetExpireTimeResultHandlerTest.java`      | ResultHandler 写回                                                                                                                                                               |
| `host/ops/getexpiretime/GetExpireTimeTaskIT.java`                 | SSH Task 实际执行                                                                                                                                                                  |
| `host/ops/collecthostinfo/HostCollectionTargetResolverTest.java`  | **选账号「可连接性优先」** (v1.5): root 密码错+sudo_pass 成功→选 sudo_pass / 仅普通账号可连→选普通(采集命令免 sudo) / 全部未检查→退化按权限降序选 root / 多 SUCCESS→SUCCESS 池内按权限降序 / 显式 accountId override / DISABLED 主机硬排除 |
| `host/ops/resetexpiry/ResetExpiryTargetResolverTest.java`         | **代操作账号选择** (v1.5): NORMAL 目标选可连的 sudo 账号 / ROOT 目标自身密码错→退化为 sudo_pass 代操作 / ROOT 自身可连→保持自操作 / 全部未检查→退化按权限降序 / 无可 sudo 账号→`noExecutorKeys` 标记走快速失败                             |
| `host/service/impl/AccountExpireTimeOutcomeServiceImplIT.java`    | ResultHandler 事务隔离                                                                                                                                                             |
| `host/service/impl/AccountOperationServiceImplExpireIT.java`      | service 入口                                                                                                                                                                     |
| `host/service/impl/HostOperationServiceImplIT.java`               | submitCollect 业务入口                                                                                                                                                             |

### 进程纳管测试（`it/process/` + `process/`，v2）

| 文件                                                                  | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| ------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `it/process/ProcessStopEndpointIT.java`                             | **stop 端点 observeSeconds 校验 IT (2026-09-04 观察选项)**: -1/121 → 30_085; 0/20 接受且落 task configJson (选择可审计); 缺省不传 → 接受 (向后兼容); 只测提交链路不跑 SSH                                                                                                                                                                                                                                                                                               |
| `it/process/ProcessManagedServiceIT.java`                           | 纳管 Service 业务校验 (deployPath 黑名单 / **v4: 任何状态强制删除含 ACTIVE** / 标签绑定 / **update 改名: 成功+重复拒绝+自身同名保留+blank 拒绝**) + **v3: applyStartAutoBind 落库 (写 main_pid+身份字段+ACTIVE / 重绑计数清零 / winnerNull 防御)** + **2026-09-10: debugRunning 三态生命周期 (debug 启动→true / 正常→false / 停止·判死→null) + lastHealthCheckAt (ALIVE/FAILED 结论刷新, 从未探活 null)** + **v2 (2026-09-22): 空特征草稿契约翻转 (create 不传特征可建)**                                                      |
| `it/process/ssh/ProcessManagedSshIT.java`                           | 进程纳管 SSH 端到端 (test-patterns / confirm-bind / update-match-patterns / applyStopVerifiedFailed (**v3: 传 winner/meta, 断言换绑后 processUser/cwd/startTime/cmdline 当场重建**) / applyStopResult 落库; confirm-bind 断言 debugRunning=null 强绑非平台启动 2026-09-10; **v2 2026-09-22: multiCandidate 重写 + 排除特征 / cwd 特征 / 无特征草稿新用例**)                                                                                                                      |
| `it/process/ssh/ProcessHealthCheckSshIT.java`                       | 探活 SSH 端到端 (ALIVE/REBIND/FAILED/DRIFT_MULTI)                                                                                                                                                                                                                                                                                                                                                                                         |
| `it/process/ssh/ProcessStopSshIT.java`                              | stop 信号命令 + 等死 + 死后观察 SSH 端到端 (**v4 2026-10-26: mega chain 拆除** — TERM/KILL 信号命令逐条真实下发命中 + JVM 等死轮询复用 isAlive 走真实通道; probe 漂移→1 候选 STOP_VERIFY_FAILED(+新PID) / ALIVE→STOP_TIMEOUT / 探测短路 STOP_ALREADY_DEAD; **@TestPropertySource 注入 stop-grace-sec=1**); stub 约束: kill -0 同串只 stub ALIVE, 靠 ps user 漂移触发 matchBranch; 用例均为第一轮即命中 (不烧 20s 观察窗口), 多轮路径由单测覆盖                                                                                                                                                                                    |
| `process/ops/stop/ProcessStopVerificationTest.java`                 | 停止阶段语义 (**v4 2026-10-26**, mock ProcessHealthChecker): 优雅 TERM→JVM isAlive 等死轮询→未死升级 KILL (死亡期内无 KILL) / 强制直接 KILL 无 TERM / 自定义 exec_stop heredoc 无内联升级+脚本后仍存活 JVM 升级 / 死后多轮观察 FAILED/REBIND/DRIFT_MULTI/ALIVE/异常五路 + 多轮 FAILED→REBIND / 全程 FAILED→STOPPED + PGID 降级 + 信号命令异常探测兜底 + **windowMs=0 do-while 首轮必跑红线**; 构造器注入短窗口)                                                                                                                                                                                                                                                                                |
| `process/ops/start/ProcessStartVerificationTest.java`               | **启动预匹配 + 多轮轮询语义 (2026-09-01 改造 v2→v3, mock ProcessPatternMatcher + SshConnection)**: 预匹配候选=1→START_PRE_MATCH_READY(+winner/meta, message 引导确认绑定) / 候选=N→DRAFT (均不执行启动命令, verify conn.exec never) / 候选=0+无 execStart→FAILED(消息"无启动命令") / 预匹配=0 后第一轮轮询=1→**START_MATCH_ACTIVE**(执行一次命令, match≥2 次, ResultHandler 走 applyStartAutoBind) / 全程 0→窗口耗尽 FAILED / 轮询 0→N→DRAFT / **v4: exec 异常不立即判失败—记录 execAnomaly 进观察轮询定生死 (命中=1→MATCH_ACTIVE 修复「超时但实际启动成功」误判; 窗口耗尽 FAILED 文案附异常上下文)** / 轮询匹配异常→fail"未确认" / ACTIVE 拒 start; 构造器注入短窗口 |
| `process/ops/start/ProcessStartResultHandlerTest.java`              | **start ResultHandler 按 code 分派 (v3)**: START_MATCH_ACTIVE→applyStartAutoBind(ACTIVE 自动绑定) / START_PRE_MATCH_READY→applyStartResult(READY) / MULTI→DRAFT / NO_MATCH_TIMEOUT→FAILED / onFailure→applyStartFailure; 锁定"命令执行后命中≠预匹配发现"双语义; **2026-09-10: config.debug 透传 applyStartAutoBind (eq(false)/eq(true) 两用例)**                                                                                                                  |
| `process/service/internal/DeployPathProbeTest.java`                 | **部署目录探测器单测 (2026-09-10, mock factory/transport 九用例)**: 相对路径 INVALID 不打 SSH / host 缺失·DISABLED / account 缺失·不归属 / stat 成功 EXISTS / SSH_FX_NO_SUCH_FILE NOT_FOUND / SSH_FX_PERMISSION_DENIED NO_ACCESS(视为存在) / 其他 SftpException UNREACHABLE / factory BusinessException 原因透出 / 意外异常 UNREACHABLE                                                                                                                                       |
| `process/ops/restart/ProcessRestartVerificationTest.java`           | **restart stop+start 语义 (v4 2026-10-26 双 outcome, mock SshConnection + ProcessPatternMatcher + ProcessHealthChecker)**: 状态校验 DRAFT 拒 / stop 走 ProcessStopSupport 完整实现 (TERM 组·单进程信号与 processStop 同源 / 宽限到点升级 KILL / 已死短路跳 stop) / **结局未确认中止 start**: ALIVE→STOP_TIMEOUT / REBIND→STOP_VERIFY_FAILED(+newPid) / 观察异常→UNVERIFIABLE (verify matcher never—不靠预匹配倒推) / **force=true 直接 KILL+等死 (v5 killWaitSec, 测试构造器注 killWaitSec=0 免烧时)** / start 预匹配=1→READY 无 start 命令 / 轮询第一轮=1→**START_MATCH_ACTIVE** / 全程 0→超时 FAILED; 构造器注入短窗口                                               |
| `process/ops/restart/ProcessRestartResultHandlerTest.java`          | **restart ResultHandler 按 code 分派 (v4 双 outcome 2026-10-26)**: START_MATCH_ACTIVE→applyStartAutoBind / START_PRE_MATCH_READY→applyRestartResult(READY) / MULTI→UNTRACKED / NO_MATCH_TIMEOUT→FAILED / **STOP_TIMEOUT/STOP_EXEC_FAILED→applyStopFailure (FAILED+保留 main_pid, 不再落 STOPPED)** / **STOP_VERIFY_FAILED→applyStopVerifiedFailed (ACTIVE±换绑 newPid)** / onFailure→applyStopFailure (**applyRestartFailure 已删除**)                                                                                                                                                                                 |
| `process/service/internal/ProcessPatternMatcherTest.java`           | 特征匹配解析 + readProcMeta                                                                                                                                                                                                                                                                                                                                                                                                                |
| `process/ops/healthcheck/ProcessHealthCheckTargetResolverTest.java` | **2026-09-08 新增 批量 Resolver 单测** (不依赖 Spring/MySQL): 同主机多纳管 identity 重复但 targetId 不同 (不去重) / 多账号 identity 不同 / 全删空集 / 关联 host·account 已删跳过 / 旧单值路径兼容 (processIds null → resolveOne 包装) / 全空空集                                                                                                                                                                                                                                        |

### 测试基础设施（`support/`）

| 文件                                         | 作用                                                                                                                                                                                                                                                                                                                                                                                       |
| ------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `support/IntegrationTestBase.java`         | IT 基类：@SpringBootTest + MockMvc + `@AfterEach` TRUNCATE 18 张业务表 (user/import/item/task/scheduled/log/label/host_account/process_managed/host, 无 FK 顺序无关; QRTZ\_* 不 TRUNCATE, 按 group 删 Quartz job) + `createHost`/`createAccount`/`createUser`/`loginAndGetToken` helper                                                                                                                 |
| `support/CannedCommands.java`              | **(src/main 下)** in-JVM sshd 的"罐头命令"工厂: 预设命令 → (stdout/stderr/exitCode/sleepMs/disconnectMidway) 映射, 让 Apache MINA sshd 返回与真实服务器一致的响应 (配合 EmbeddedSshdExtension 用)                                                                                                                                                                                                                       |
| `support/ItemTableConstants.java`          | per-op 子项表 (`account_check_item` / `host_collect_item` / `process_op_item` / `systemd_op_item`) 表名与列名常量集中位置, 跨层引用防止拼写漂移                                                                                                                                                                                                                                                                  |
| `support/RemoteFailureKeywords.java`       | **远端 stderr 失败关键词判定集中处 (2026-09-21)**: `isSudoAuthFailure` (原先 3 份重复 — `ResetExpiryCommands` / `SystemdCommands` / file `SudoSession` 内联) + `isNotInSudoers` / `isRequireTty` / `isPasswordRequired` (原 SudoSession 内联) + `isChpasswdPolicyRejection` / `isChpasswdFailure` (超集, 含通用 failure); **刻意只留英文关键词** — 译文随 sudo/PAM 版本漂移, 穷举等于赌文案; 主防线是命令层 `LC_ALL=C`, 本类失准的后果限于"失败分类/文案偏差"不影响成败 |
| `support/SshdTestProperties.java`          | sshd-test 配置（in-JVM / 容器 / 真实远端主机 三档 opt-in）                                                                                                                                                                                                                                                                                                                                                |
| `support/EmbeddedSshdExtension.java`       | JUnit 5 Extension：启动 in-JVM sshd                                                                                                                                                                                                                                                                                                                                                         |
| `support/AccountImportTestSupport.java`    | Excel 导入测试 helper                                                                                                                                                                                                                                                                                                                                                                        |
| `support/LogCapture.java`                  | 测试日志捕获（logback ListAppender）                                                                                                                                                                                                                                                                                                                                                             |
| `support/ReflectionProbe.java`             | 反射探针（测私有方法）                                                                                                                                                                                                                                                                                                                                                                              |
| `support/ApplicationTestContextSmoke.java` | Spring Context 启动 smoke 测试                                                                                                                                                                                                                                                                                                                                                               |
| `resources/application-test.yml`           | 测试 profile：`stone_plus_test` DB + AES key 与生产一致 + Worker poll 200ms + AuthFilter/RBAC 关闭 + Quartz schedule 关闭                                                                                                                                                                                                                                                                            |

### 文件管理测试（`file/` + `common/util/`）

> 这几个测试**不在 `unit/` 下** — 它们与被测类同包同目录（早期写在 `unit/` 后随 file 包落地迁移）。按包路径找，不要按 `unit/` 找。

| 文件                                                | 作用                                                                                                                                                                                          |
| ------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `common/util/ShellQuoteTest.java`                 | POSIX 单引号引用 (单引号 `'` 转义 / 注入 payload 字面化 / UTF-8 往返)                                                                                                                                        |
| `file/service/PosixPermissionsTest.java`          | 9 位权限解析/组装/展示 (permBits 剥离类型位 / parseOctal / toDisplay / effectiveTriple owner→group→other / withTypeBits 保类型位)                                                                             |
| `file/service/FileErrorTranslatorTest.java`       | SFTP 状态码映射 + 三要素文案 (账号/路径/远端原因 + SFTP 错误锚点) + BusinessException 透传 + **UncheckedIOException 解包** (SftpException cause → 正确分类 / 普通 IOException → 连接失败 / 无关 RuntimeException → 仍走兜底)          |
| `file/service/FileDownloadTicketServiceTest.java` | 票据 issue/peek (不消费)/claim (原子单次) / 过期拒 / purge 只清过期 / 唯一性                                                                                                                                   |
| `file/service/FileDeleteServiceTest.java`         | 两阶段删除: preview 遍历 (单文件根/软链根按 remove 删链接/目录后序先删文件) + delete 确认词错误拒绝                                                                                                                          |
| `file/detect/TextDetectorTest.java`               | 探测三态 — 非普通文件 BINARY / file 命令 binary+unknown-8bit 拒 / exit 127 降级 NUL+可打印率 / **exec+read 双失败 → UNKNOWN (区别于 BINARY)** / 空文件 TEXT / tooLarge 标记                                              |
| `file/audit/FileAuditServiceTest.java`            | 审计旁路落库: record 全字段填充 / 失败填 error / **mapper 抛异常不向上传播** / 无 conflictCount 重载默认 0 / `countRecentEdits` 返回值与异常返回 0 / 超长路径截断加后缀                                                                 |
| `file/dto/SaveContentRequestValidationTest.java`  | 保存内容请求校验: baselineMd5 不可为空 (缺失即拒绝保存) / 有值通过 / 其余字段保持原有必填约束                                                                                                                                  |
| `file/dto/FileScopeTest.java`                     | `sudoCapable()` 判据 (ROOT/SUDO\_* → true, NORMAL/账号类型缺失 → false, 保守判定) + scope 字段透传                                                                                                          |
| `file/elevated/SudoCommandsTest.java`             | 高权限命令字面量: 三型前缀 (ROOT 无 / NOPASS `-n` / PASS `-S`) + stdin 密码行带换行 + 路径单引号转义 (含 `'`) + find -printf 的 7 字段 NUL 格式 + `head -c` 上限 + 位置参数式覆盖脚本 (含 `>` 而非 cp) + mktemp 模板                        |
| `file/elevated/ElevatedListingTest.java`          | find -printf 解析: 多记录 / 软链按链接判定 / setuid+sticky 位剥到低 9 位 / 纳秒右补零 / **半条记录丢弃并标 truncated** / 顶到字节上限标 truncated / **无 NUL (BusyBox find) 必须报错而不是当空目录** / 文件名含空格换行 / 无 passwd 条目回落数字 / 畸形数字字段退化 |
| `file/elevated/SudoSessionTest.java`              | 提权前缀与 stdin (PASS 才喂密码, 且密码不进命令行) + runAsLogin 不加前缀 + **失败分类** (密码错→30_126 / 不在 sudoers→30_125 / requiretty→30_127 / 127→30_123 / 超时→30_112) + assertSudoOk 不把业务失败误报成提权失败 (反之亦然)            |
| `file/elevated/SudoSessionFactoryTest.java`       | 提权闸门: NORMAL / 类型缺失 → 30_125 且**不取密码、不碰远端** / ROOT 与 NOPASS 不碰 CredentialProvider / PASS 缺密码→30_126 / 密码不进异常文案                                                                              |
| `file/elevated/ElevatedListerTest.java`           | 高权限列目录: 非空解析 / **空输出 + `test -d` 成功 = 空目录** / 空输出 + 不存在 = 30_110 / 提权失败穿透为 30_125 (不伪装成空目录) / 字节上限来自配置                                                                                      |
| `file/io/SudoFileIoTest.java`                     | 高权限写四步顺序 (mktemp → SFTP 落临时文件 → `sudo sh -c 'cat > 目标'` → rm -rf) / **不用 tee、不删目标** / PASS 的密码与内容不同占 stdin / 畸形临时目录既不再写入也不去 rm / 清理失败不影响保存 / 读返回原始字节 (GBK) / md5 复用普通通道解析且拿不到返回 null        |
| `file/service/PathGuardElevatedTest.java`         | 高权限路径守卫: readlink canonical / 空输出→30_110 / **`/proc /sys /dev /run` 黑名单按 canonical 判定 (root 下唯一防线)** / 服务入口仍锁死 / 提权失败不被伪装成"文件不存在"                                                           |
| `distribution/service/FileDistImportServiceTest.java` | Excel 解析 + 静态校验 (14 列): 示例行按 `(示例)` 后缀跳过 / 必填缺失点名列名 / 下拉值非法 / 跨列规则 (本机源必须留空源主机账号) / 命令列保留内部换行 / 主机账号现查现挂 |
| `distribution/service/FileDistExecuteServiceTest.java` | 执行 harness: submit 门槛 (预检未过拒 / 实时行表计数 / 无效行需 confirmSkip) / 终态派生 (取消优先 / 全跳过算 SUCCESS) |
| `distribution/service/FileDistRowExecutorTest.java` | 单行状态机: 阶段流转与失败分类 |
| `distribution/support/FileDistSupportTest.java`    | 模板契约 + 路径工具 + 命令日志 (父目录/末段名称拆分 · 平台标记命名族 · 脱敏只作用 USER 命令) |
| `it/FileDistImportServiceIT.java`                  | 导入 IT: 覆盖重传行集替换 / 预检清空 / INVALID 行落库 (**V23 可空列修复后"填了不存在的目标主机"不再 500**) |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端测试 — 单元测试：[`tests-unit.md`](tests-unit.md)
- 后端测试 — 集成测试：[`tests-it.md`](tests-it.md)
