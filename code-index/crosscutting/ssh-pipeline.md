# SSH Pipeline 设计概述

> **代码位置**：`io.github.alablan.stoneplus.ssh.core.SshTaskPipeline`
> **职责**：SSH 任务管道：从目标解析到执行、结果落地、双重反压（线程池 + Semaphore）的完整链路。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## SSH Pipeline 设计概述（`SshTaskPipeline`）

> **目的**：把"一批主机执行同一个 op"封装成可并发、可超时、可追踪的标准化流程。**所有业务方 op 都走这一条路径**。

### 流程骨架（6 步）

1. **config type 早校验** — 入口 `op.configType().isInstance(config)`，类型不匹配立即抛 `IllegalArgumentException`，**替代之前延迟到 Jackson 反序列化才报错的"晚失败"**。把"传错 config"从 Worker 跑到一半才发现，提前到 Pipeline 入口
2. **解析 targets** — `op.targetResolver().resolveTargets(config)` 返回 `List<ResolvedTarget>`（2026-09-08 起；旧 `resolve()` 经 default 桥接包装为 `ResolvedTarget(identity, null)`，现有 op 零改动兼容）
3. **TCP 预检**（2026-09-11 新增，`op.tcpPrecheck()` opt-in，仅 checkSsh / getExpireTime / resetExpiry 启用）— 按 (ip, port) 去重后并发裸 TCP 探测（不走 JSch）：两段式 3s 快筛 + 对齐 `connect-timeout` 二试（探测绝不比 SSH 先放弃，消除慢建连主机假阴性），重试仍失败判不可达。NG 主机的目标**不提交 SSH 任务**，直接 failOutcome → ResultHandler 写 `FAILED` + CONNECT_TIMEOUT/NETWORK_ERROR（传输层可达性是主机属性，同主机目标共享结论）；（轮转重排见步骤 3.5，已独立于预检）
3.5. **按主机轮转重排**（2026-11-19，`op.interleaveByHost()` 默认 true，所有 op 默认启用）— survivors 按 (ip, port) 分组、组间轮转重排（每波各取一个），把同主机目标在提交队列里拉开，同 IP 并发从"整组连排"降到 ~2（组数 ≥ 并发时 ~1），避开目标 sshd MaxStartups 10:30:100 的随机断连假失败。位置在预检之后、提交循环之前；**独立于 TCP 预检**（原实现锁在预检分支内，探活等无预检 op 走不到，现抽出）。只改提交顺序，不改 identity / targetId / 结果归属；单目标 op 行为不变。是排序启发式非硬并发闸（慢主机占线程时同 IP 仍可能短暂 >2，硬上限需另设 per-host 信号量）。需保 DB 提交顺序的 op 可 override false。单测 `SshTaskPipelineInterleaveTest` 锁契约
4. **并行执行** — 每个 survivor 走 `CompletableFuture.supplyAsync(..., sshExecutor)`：
   - 新建 `JschSshConnection`（一次性连接，用完即关）
   - 调 `task.execute(conn)` → `TaskResult`
   - 包成 `TaskOutcome(result, start, end, commandLog)` — **Pipeline 端统一计时**，同时携带 `LoggingSshConnection` 采集的命令日志
5. **收集结果** — `future.get(remaining, timeout)`：超时 / 取消 / 异常都产出一个 outcome（带对应 category）。**2026-09-11 修正**：死线打穿分支先查 `future.isDone()` 救回已完成结果（`getNow`），只有真没轮到执行的才 cancel + 标 `NOT_EXECUTED`（旧实现把已完成的也判"全局超时未开始"并丢弃，产生假失败污染）
6. **汇总** — `op.aggregate(outcomes, config, ctx)` → `OperationSummary`；结果分发两条路径：
   - **逐条**（默认，`op.parallelResultDispatch()=false`）：每收到一个 outcome 立刻调 `onSuccess / onFailure`（NOT_EXECUTED 的被 dispatchResult 守卫跳过，不写 last_check\_*，item 表照写）
   - **攒批并行**（2026-11-19，`op.parallelResultDispatch()=true`，仅探活）：所有 outcome（含预检）经 dispatchResult 守卫后攒进 `dispatchBatch`，汇总前一次交 `ResultHandler.dispatch`；探活 override 用 `resultDispatchExecutor` 并行写库 + `allOf().join()` 等全部完成。守卫逻辑两路径共用（只在 dispatchResult 一处），保证 itemWriter 读业务态时已落库。适用前提：每 outcome 写不同行+独立事务（账号类同主机竞争，勿开）

### 接口对称性（op bean 一等公民）

`SshTaskPipeline.execute(SshOperation<?> op, SshOperationConfig config, OperationContext ctx)`：

- 入参是 `SshOperation<?>` **bean**，**不是** `String opName`。op 在 SSH 框架内部全程是一等公民（入口 op bean，内部 op bean，不再降级成字符串再查回来）
- 调用方注入 op bean（如 `@Autowired CheckSshOperation checkSshOp`）→ 直接传入；Pipeline 不再做 `registry.find(opName)` 这种"拆成两半再拼回去"的半成品抽象
- **分层契约**：SSH 框架层（Pipeline）传 op bean；Task 数据层（`task.op_name` 列 + `TaskService.findLatestTaskByTarget(String opName, ...)`）仍用字符串 — 那是持久化契约，不强求对称

> 历史说明：早期版本有 `execute(String opName, ...)` 重载（内部 `registry.get(opName)` 后转发），目的是让 SshExecuteController / 测试代码避免 `SshOperation<?,?>` → `SshOperation<C,R>` 的泛型 cast。但这是"半成品抽象" — 调用方已经把 op bean 拿到手，Pipeline 又降级成字符串再查回来。已重构删除，重载收敛为唯一 `(SshOperation, ...)` 版本。

### 反压（两道防线）

- **Pipeline 级**：`Semaphore sshPermits`，容量 = `sshExecutor.getQueueCapacity()`。`acquireUninterruptibly` 阻塞当前线程（taskWorker / HTTP），让 sshExecutor 自然消化后归还 permit；防止 `CallerRunsPolicy` 把上层线程拖去同步跑 SSH。
- **Worker 级**：`BackpressureDecider.isActive(queueSize, capacity, threshold)`，Worker 在 `poll()` 前判定，队列占比超阈值（如 50%）则本轮跳过。

### 关键不变量

- **opName 单一真相源** — `SshOperation.name()` 是 op 名字符串的唯一出处；其他位置（Service / Controller / 测试）一律通过 `op.name()` 引用，不再硬编码 `"checkSsh"` / `"getExpireTime"` / `"collectHostInfo"` 字面量
- **config type 早校验** — `op.configType().isInstance(config)` 在 Pipeline 入口检查，类型不匹配立即抛 `IllegalArgumentException`（详见 [`ssh-pipeline.md`](ssh-pipeline.md) 步骤 1）
- **单主机失败不阻塞其他** — `AbstractSshTask.execute` 捕获所有异常 → `TaskResult.fail`；`runSingle` 兜底捕获连接 / 凭据层异常 → `TaskResult.fail(targetId 透传)`。
- **失败分类走 cause-chain 全链匹配** — `FailureCategory.classifyFromThrowable` 把整条 cause 链的 message 拼起来分类（`CONNECT_TIMEOUT` / `AUTH_FAIL` / `NETWORK_ERROR` 等），解决多层 wrapper 遮蔽根因。**exec exit≠0（无 Throwable）走 `classifyCommandOutput(stdout, stderr)`**（2026-09-11：密码过期场景 `echo OK`/`chage -l` 全部 exit=1 + stderr WARNING，此前硬编码 UNKNOWN 被埋掉）
- **NOT_EXECUTED ≠ 失败** — `NOT_EXECUTED`（2026-09-11）表示"根本没轮到执行"（死线打穿/取消），dispatchResult 跳过 Handler（不写 `last_check_*`，防止假失败污染账号状态），item 表照写审计；与 `CONNECT_TIMEOUT`（试了但超时，正常写 FAILED）严格区分。**⚠️ 但 NOT_EXECUTED 的数量不是卡死数量**（2026-10-09 实证）：`collectResults` 是**按提交顺序** `future.get(remaining)`，第 N 个卡死后排在它后面的兄弟项**连 `get` 都没轮到**就被死线连坐。所以"1 个真挂死 + N 个 NOT_EXECUTED"是常态，**每个撞死线的 task 实际通常只有 1 个真挂死目标**，判"卡了几个"只能看卡住那一个的栈
- **卡死定论走栈不走日志** — 死线时 `StuckThreadDiagnostics.dumpStuck` 打出的栈是唯一判据（`error_message='等待结果超时'` 在任务表里对应 5+ 种完全不同的根因，长得一模一样）。**判读时必须把"获取连接的每一步"都列全**：等连接（`DruidDataSource.pollLast`）/ 借出后校验（`MySqlValidConnectionChecker` → `testConnectionInternal` → `getConnectionDirect`，2026-10-09 探活事故真凶）/ 取凭据查询（`HostCredentialProvider.provide`）/ JSch 建连与读写（`com.jcraft.jsch.IO.put` 等 0.1.55 无写超时路径）。**2026-09~10 教训**：前两轮排查都盯着"等连接"（`maxWait=-1` / InnoDB 行锁）却漏了"借出后校验"，直到栈 dump 才定案 —— 排查连接池卡死时，"池没满"不能推出"没卡在池上"
- **TCP 预检 opt-in** — `op.tcpPrecheck()` 默认 false（systemd / process / collecthostinfo 行为不变），账号类 3 op 启用；传输层可达性是**主机属性**而非账号属性，预检结论按 (ip, port) 组内共享
- **任务级超时按规模派生** — 账号类 op 提交侧 `AccountOperationServiceImpl.deriveTimeoutSec`：`max(300, ceil(主机数/并发)×15s 预检 + ceil(账号数/并发)×op.perItemBudgetMillis() 认证 + 60s 余量)`，写入 `task.timeout_sec` → Worker buildContext 覆盖 OperationContext.timeout（旧实现裸奔默认 5 分钟，653 账号必打穿）；运行时封顶仍由 JSch 自带超时承担，派生值是安全网不是强制
- **写库只在 ResultHandler** — Task 只 `exec` + 解析；业务写库（`hostAccountService.recordCheckResult` / `hostService.markVerified` 等）下沉到 `ResultHandler`，Handler 自带 `@Transactional`，Pipeline 不做事务包裹。

### `SshOperationRegistry` 命名约定

| 方法                   | 行为                           | 使用场景                                                             |
| -------------------- | ---------------------------- | ---------------------------------------------------------------- |
| `find(name)`         | 返回 `Optional`                | "未注册也是合法状态" — 例如 `TaskServiceImpl.submit` 校验 op 注册时给友好错误         |
| `findRequired(name)` | 找不到抛 `IllegalStateException` | "op 必须存在" 硬约束 — 例如 `GenericTaskWorker` 从 `task.op_name` 反查 op 执行 |

> 注：早期版本有 `get(name)` 抛 `IllegalArgumentException`，已重命名为 `findRequired(name)` 并换异常类型 — `IllegalStateException` 表达"系统状态/数据不一致"，`IllegalArgumentException` 表达"调用方传错参数"，语义更准确。

### 详细去看

- 主类：`ssh/core/SshTaskPipeline.java`
- 抽象：`ssh/core/SshOperation.java` + `TargetResolver` (含 default `resolveTargets`) + `ResultHandler` + `SshOperationConfig` + **`ResolvedTarget` (2026-09-08 新增, (identity, targetId) 二元组)**
- 反压：同上 + `task/worker/BackpressureDecider.java`
- 分类：`ssh/core/FailureCategory.java`（cause-chain 工具集）
- 卡死取证：`ssh/core/StuckThreadDiagnostics.java`（**2026-10-09 新增**，死线 dump 卡死线程栈；track 在取凭据前 / finally untrack 制造"仍登记=卡死"判据；`stone-plus.ssh.stuck-dump-enabled` 开关默认开）
- 命令日志：`ssh/core/LoggingSshConnection.java` + `CommandRecord.java`
- Item 写入：`ssh/core/TaskItemWriter.java`（SPI）→ `host/ops/AccountCheckItemWriter.java`（**`checkSsh / getExpireTime / resetExpiry` 共用**，写 `account_check_item` 表）+ `host/ops/collecthostinfo/HostCollectItemWriter.java`（写 `host_collect_item` 表）+ `process/ops/ProcessOpItemWriter.java`（**v2：processStart/Stop/Restart 共用**，写 `process_op_item` 表）+ **`systemd/ops/SystemdOpItemWriter.java`（systemdStart/Stop/Restart/StatusSync 共用，写 `systemd_op_item` 表）**
- 业务实例：`host/ops/checkssh/` + `host/ops/getexpiretime/` + `host/ops/collecthostinfo/` + `host/ops/resetexpiry/` + **`systemd/ops/start/` + `stop/` + `restart/` + `statussync/` (4 个 op × 4 件套 = 16 个类)**


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- SSH 框架核心：[`ssh-core.md`](../backend/ssh-core.md)
- 异步任务与定时调度：[`task-schedule.md`](../backend/task-schedule.md)
- 全局配置与约定速查：[`conventions.md`](conventions.md)
