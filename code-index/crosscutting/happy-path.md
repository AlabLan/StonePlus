# 基本业务流程速查（Happy Path）

> **代码位置**：`跨模块流程`
> **职责**：账号检查、主机采集、纳管创建、探活、启停重启、定时探活、unit 发现、子项查询、WebShell 会话全链路。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## 基本业务流程（Happy Path 速查）

> **省略参数校验 / 鉴权 / 反压 / 重试分支**，只列主干。

### 账号导入（Excel 异步）

```
POST /accounts/import (multipart file)
  → AccountImportController.upload
  → AccountImportServiceImpl.submit
       ├─ parseExcel (EasyExcel 解析 + 模板示例行 "(示例)" 后缀整行跳过)
       ├─ 创建 AccountImportTask (PENDING)
       └─ @Async("importExecutor") processStage1
              ├─ for each row: 标签 findOrCreateByName 前置解析 (失败=行 FAILED 零落库)
              │     → upsertByIp → 查/建账号 (overwrite 决策) → 标签关联 (覆盖行非空才全量替换) → 写 AccountImportRow
              ├─ update task status (SUCCESS / PARTIAL / FAILED)
              └─ opOrchestration.afterImport(newHostIds, accountIds)
                     ├─ accountOp.submitCheck → task(checkSsh)
                     └─ hostOp.submitCollect → task(collectHostInfo)

前端轮询：GET /accounts/import/{taskId}/rows
```

### 账号新建 / 改密（自动 fan-out）

```
POST /accounts (HostAccountCreateRequest)   或   PUT /accounts/{id}/password
  → HostAccountServiceImpl.create / updatePassword
       ├─ upsertByIp (quickCreate) 或 selectById
       ├─ credentialService.encrypt (AES-128-CBC)
       ├─ save / updateById
       └─ opOrchestration.afterAccountChange(accountId, hostId, status, passwordChanged)
              ├─ 新建路径: submitCheck + submitExpire; UNVERIFIED host 再 submitCollect
              └─ 改密路径: 只 submitExpire (清 pending 让 worker 跑)
```

### 运维 op 异步执行（三段式 URL）

```
POST /accounts/{id}/check            (单)
POST /accounts/check/batch           (批, body: accountIds[])
POST /accounts/check/all             (全, body: hostStatusFilter?)
  → AccountOperationController.checkSingle / checkBatch / checkAll
  → AccountOperationServiceImpl.submitCheck
       ├─ 解析 accounts (显式 ID 或 全集)
       ├─ DISABLED host 拦截
       ├─ submitAccountOp(checkSshOp, ..., this::buildCheckSshConfig)
       │    ├─ buildCheckSshConfig: CheckSshConfig + accountIdByIdentityKey
       │    └─ taskService.submitManual(checkSshOp.name(), config, ...) → task (PENDING)
       └─ 返回 TaskVO.pending(taskId, count)

Worker (后台):
  GenericTaskWorker.poll (定时 + 反压)
    → execute(task) → claimRunning (CAS) → 检测取消
       → pipeline.execute(checkSshOp, config, ctx)
            ├─ AccountCheckTargetResolver.resolve → List<HostIdentity>
            ├─ for each: sshPermits.acquire → supplyAsync(runSingle, sshExecutor)
            │     └─ JschSshConnection → CheckSshTask.doExecute("echo OK") → TaskResult
            ├─ collectResults (future.get + 全局超时)
            └─ aggregate → OperationSummary
       → CheckSshResultHandler.onSuccess / onFailure  → hostAccountService.recordCheckResult
       → TaskItemWriter.write(taskId, outcomes) → per-op item 表落库 (account_check_item / host_collect_item)
       → markFinished (SUCCESS / PARTIAL / FAILED)

前端轮询：GET /tasks/{taskId}  或  GET /accounts/{id}/last-check-task (反查)
```

### 主机资产采集（流程同上，op = `collectHostInfo`）

```
POST /host/{id}/collect-info?accountId=X     (单, 可指定账号)
POST /host/collect-info/batch                (批, body: hostIds[])
POST /host/collect-info/all                  (全)
  → HostOperationController → HostOperationServiceImpl.submitCollect
       └─ taskService.submitManual(collectHostInfo, config, attributes)

Worker 路径:
  CollectHostInfoOperation.createTask
  → CollectHostInfoTask.doExecute (执行 uname / lscpu / free / df / sysfs DMI 等 14 字段命令)
  → CollectHostInfoResultHandler.onSuccess → hostService.markVerified (写 14 字段 + status=VERIFIED)
  → CollectHostInfoResultHandler.onFailure → hostService.markFailed (status=FAILED + lastCollectError)
```

### 任务查询 / 取消 / 重试

```
GET    /tasks/{id}                    → TaskDetailVO (纯 task 表信息: 状态 + 进度 + 计时)
GET    /tasks?opName=&status=         → 分页列表
POST   /tasks/{id}/cancel             → 仅 PENDING/RUNNING 可取消
POST   /tasks/{id}/retry?operator=X   → 仅 FAILED 可重试; 自动 +1 retry_count
```

### per-op 子项查询（下沉到业务 Controller）

```
# 账号检查类 (checkSsh / getExpireTime 共用 account_check_item 表)
GET    /accounts/check-items?taskId=X&current=&size=&success=&ip=&category=   → 按任务分页 + 过滤 (不含 commandLog)
GET    /accounts/{id}/check-items?current=&size=       → 按账号分页 (不含 commandLog)
GET    /accounts/check-items/{itemId}                  → 子项详情 (含 commandLog)

# 主机采集类 (collectHostInfo 用 host_collect_item 表)
GET    /host/collect-items?taskId=X&current=&size=&success=&ip=&category=     → 按任务分页 + 过滤 (不含 commandLog)
GET    /host/{id}/collect-items?current=&size=         → 按主机分页 (不含 commandLog)
GET    /host/collect-items/{itemId}                    → 子项详情 (含 commandLog)
```

### 临期账号（查询 + 定时自动延期）

```
查询: GET /accounts/expiring?days=7
  → AccountController.pageExpiring → IHostAccountService.pageExpiring
       (password_expire_time != NULL && <= now+days, 升序; 前端勾选后走 POST /accounts/reset-expire/batch)

定时: scheduled_task(targetFilter={"mode":"EXPIRING_WITHIN","expireWithinDays":7}, op=resetExpiry)
  → ScheduleTriggerService.trigger → ScheduleTargetResolver.resolveAccountTargets
       ├─ 空集 → taskService.submitScheduledSkipped (SKIPPED 终态)
       └─ 非空 → submitResetExpiryScheduled → 现有 resetExpiry 链路 (身份分层 / 写 log / fan-out)
```

### 凭据解密链路（不持久化明文）

```
SSH task 需要密码时:
  SshTaskPipeline.runSingle → credentialProvider.provide(HostIdentity)
  → HostCredentialProvider (业务实现)
       └─ HostAccountMapper.selectByIpAndUsername → 解密 password (AES-128-CBC, key=STONE_PLUS_AES_KEY)
       └─ 返回明文密码 (仅本任务使用, 不缓存)
```

### systemd 服务纳管 (CRUD + 启停重启 + 探活)

```
# 创建纳管 (EXISTING 入口纳管后自动探活, TO_INSTALL 入口落 UNKNOWN 仅可探活)
POST /systemd {hostId, accountId, unitName, entryMode: EXISTING|TO_INSTALL}
  → SystemdServiceController.create
  → systemdService.create(entity, labelIds)  (校验 + 默认填充 + 绑标签)
  → 若 EXISTING → probeAfterCreate → syncStatus 同步探活 (失败不阻断, 落 lastSyncError)

# 探活 (同步, 失败也返 200 落 lastSyncError)
POST /systemd/{id}/status-sync
  → SystemdServiceController.statusSync
  → systemdService.syncStatus
       ├─ prober.probe(hostId, accountId, unitName) (自建连接)
       │     └─ systemctl show -p LoadState,ActiveState,...
       │     └─ SystemdCommands.parseShowOutput → SystemdUnitSnapshot
       ├─ SystemdCommands.mapState(loadState, activeState) → 业务态 (LoadState 优先短路 UNTRACKED)
       └─ applySnapshot (全量刷新含 lastSyncAt+lastSyncSuccess=true 清 lastSyncError)
 失败时: markSyncFailure (不改 serviceState, 写 lastSyncError)

# 启停重启 (异步 task, 提交门禁 + task 内二次防御)
POST /systemd/{id}/start|stop|restart
  → SystemdServiceController.start|stop|restart
  → checkMutable (state.actionable() + !unmanageable + ROOT/SUDO_* 账号)
  → taskService.submitManual(startOp|stopOp|restartOp.name(), config, ...)
  → 返回 TaskVO.pending(taskId, 1)

Worker:
  GenericTaskWorker.poll → execute(task) → claimRunning (CAS)
  → pipeline.execute(startOp|stopOp|restartOp, config, ctx)
       ├─ SystemdStartTargetResolver.resolve → List<HostIdentity> (单实体)
       ├─ for each: sshPermits.acquire → supplyAsync(runSingle, sshExecutor)
       │     └─ JschSshConnection → SystemdActionTask.doExecute
       │            ├─ 重查记录 (防御并发) → checkCommonGates (二次门禁)
       │            ├─ SystemdOpSupport.executeAction
       │            │     ├─ 按账号类型构建 systemctl <action> <unit> (ROOT / sudo / sudo -S+stdin)
       │            │     ├─ exec 60s 阻塞到 job 完成 → exit 失败分类
       │            │     └─ 4×1.5s 短轮询 systemctl show 收敛瞬态
       │            └─ TaskResult.success(data={code, snapshot})
       ├─ collectResults → aggregate → OperationSummary
       │     └─ 每 outcome 立即调 SystemdStartResultHandler.onSuccess / onFailure
       │            ├─ onSuccess: 按 code 映射业务态 → applyActionResult (快照非空全量刷新, 空时仅业务态+lastChange*)
       │            └─ onFailure: markSyncFailure (不改 serviceState, 写 lastSyncError + lastChange*)
  → SystemdOpItemWriter.write → systemd_op_item 批量插入
  → markFinished

# 定时探活 (systemdStatusSync 可挂调度, ALL 不过滤态; 2026-09-08 起批量: 一个 task 装 N 个 item)
scheduled_task(targetFilter={mode:ALL|SPECIFY}, op=systemdStatusSync)
  → ScheduleTriggerService.trigger
  → resolveSystemdTargets (statusSync includeAllStates=true → 全量; restart includeAllStates=false → 仅 RUNNING)
       ├─ 空集 → taskService.submitScheduledSkipped (SKIPPED 终态)
       └─ 非空 → systemdOperationService.submitStatusSyncScheduled (一次提交 1 个 task, config 持 serviceIds 列表, totalCount=N)
            └─ Worker 执行 → pipeline.execute → resolveTargets 批量解析每纳管一个 ResolvedTarget(identity, serviceId)
                 → createTask(ResolvedTarget) 从 target.targetId() 取 serviceId
                 → 每 outcome 一条 systemd_op_item (ItemWriter 本就按 targetId 写, 零改动)
                 → ResultHandler 从 outcome.result().targetId() 取 serviceId 兜底 config.getSingleServiceId()

# 远端 unit 发现 (纳管创建页候选)
POST /systemd/discover-units {hostId, accountId}
  → SystemdServiceController.discoverUnits
  → systemdService.discoverUnits
       ├─ prober.discoverUnits (自建连接跑两条 list 命令)
       │     ├─ systemctl list-units --type=service --all --no-legend --no-pager (运行状态)
       │     └─ systemctl list-unit-files --type=service --no-legend --no-pager (补未加载 unit + unitFileState)
       └─ mergeUnitSources → List<SystemdUnitEntry> 按 unitName 排序

# 子项查询 (任务详情页命令记录)
GET /systemd/op-items?taskId=X   → 按任务分页 (不含 commandLog)
GET /systemd/op-items/{itemId}   → 子项详情 (含 commandLog)
```


### WebShell 终端（WebSocket + SSH 双向字节流）

```
# 前置：前端已选 hostId / accountId, 浏览器 new WebSocket
WS 握手 ws://host:8080/ws/terminal?hostId=X&accountId=Y&token=<Bearer>
  → Tomcat → AuthFilter (filter 链)
       ├─ header 优先: Authorization: Bearer 缺失
       └─ query 兜底: isWebSocketUpgrade (三件套) && WS_TERMINAL_PATH.equals(uri)
            → sessionService.findActiveByToken → user 写入 SecurityContext
  → TerminalWebSocketConfig 拦截器链
       ├─ originGuard: null Origin → 403;
       │     白名单非空 → contains(origin.toLowerCase) 命中 → 通过;
       │     白名单空 → isSameOrigin(scheme/host/port) → 通过
       └─ AuthHandshakeInterceptor: SecurityContext.get() 取 user, GUEST 拒 → 写入 WS attributes
  → 握手成功 → TerminalWebSocketHandler.afterConnectionEstablished
       └─ shellExecutor.execute(异步, 防握手线程挂等)
             ├─ buildRequest: parseQuery → hostId/accountId/clientIp → TerminalAccessService.resolve
             │     (校验 host 存在+非DISABLED+账号存在+归属本机)
             ├─ manager.open(OpenRequest)
             │     ├─ tryAcquire Semaphore permit; 单用户数 < limit
             │     ├─ sessionFactory.create: CredentialProvider.provide(现查现解密明文密码,栈上不缓存)
             │     │   → client.connect(identity).verify(timeout) → session.addPasswordIdentity
             │     │   → session.auth().verify(timeout).isSuccess() (认证失败必须 quietlyClose 半开 session)
             │     ├─ new MinaShellSession(id, session, identity, ptyConfig, timeout)
             │     ├─ 注册 onClosed listener: sessions.remove + releasePermit(CAS) + dispatchClosed
             │     ├─ sessions.put (先 put 后 start, 防远端秒退 race)
             │     ├─ shell.start(): createShellChannel + setPtyType/Columns/Lines + setUsePty(true)
             │     │     + setOut/setErr(pumpStream) 让 MINA IO 线程泵数据; 远端 close future listener
             │     ├─ if (!state.isActive()) throw (start 失败 listener 已自清)
             │     └─ dispatchOpened → AuditShellSessionListener.onOpened → TerminalAuditService.recordOpened
             │          → terminal_session insert (ended_at=NULL, 进行中记录)
             ├─ if (!ws.isOpen()) managed.shell.close(CLIENT_CLOSE)  (建连期间 ws 已关兜底 1)
             ├─ onOutput 注册: shell.onOutput((chunk,off,len) -> sendOutput(out, ...))
             ├─ managed.touch()
             ├─ extractorsByWsId.put(wsId, new CommandExtractor(redactionChain, fireCommand))
             ├─ sessionsByWsId.put(wsId, managed)
             ├─ if (!ws.isOpen()) 自清两张表 + shell.close(CLIENT_CLOSE)  (建连期间 ws 已关兜底 2)
             └─ sendJson({type: "started", sessionId})
       浏览器侧 xterm.js 接管显示 shell

# 入站 (浏览器 → 主机)
handleBinaryMessage(ws, BinaryMessage)
  ├─ payload.remaining() → bytes (拷贝, payload 可能是 direct buffer)
  ├─ managed.touch()
  ├─ shell.write(bytes)  → MINA 写入远端 stdin + flush
  └─ CommandExtractor.feed(bytes)  (审计管道, 与数据流解耦)
       └─ AnsiEscapeFilter.filter → LineAccumulator.feed (字节累积, UTF-8字符级退格, CRLF归一)
            └─ flushLine → onLine → expectPassword?
                 ├─ true → "******" (sudo -S 下一行密码)
                 └─ false → RedactionChain.redact (全量应用) → (text, redacted)
                      └─ expectPassword = command.startsWith("sudo ") && command.contains(" -S")
                      └─ lineConsumer.accept(cmd, redacted)
                           → manager.fireCommand → AuditShellSessionListener.onCommand
                                → TerminalAuditService.recordCommand (truncate 4KB + 列宽钳制 65535)
                                     → terminal_session_command insert

# 出站 (主机 → 浏览器)
MINA IO 线程 → MinaShellSession.pumpStream.write(chunk)
  → dispatchOutput (state==ACTIVE 才派发)
       → OutputSink 回调 (Handler 注册的) → sendOutput(out, chunk, off, len)
            → synchronized(ws) ws.sendMessage(BinaryMessage)  (Tomcat basic remote 不允许并发写)
            └─ 背压/IO 异常映射: SessionLimitExceededException → close(BACKPRESSURE) / IOException → close(IO_ERROR)
  浏览器侧 xterm.js 渲染

# resize (浏览器窗口变化)
handleTextMessage(ws, {type:"resize", cols, rows})
  → managed.shell.resize(cols, rows)
       → 缓存 pendingColumns/pendingLines (synchronized resizeLock) + ACTIVE 时调 sendWindowChange
       → 非 ACTIVE: start() 末尾 applyPendingResize 补发

# 关闭 (任一路径)
用户正常关: 浏览器 ws.close() → afterConnectionClosed → sessionsByWsId.remove + shell.close(CLIENT_CLOSE)
浏览器关tab: TCP FIN → Tomcat 感知 → afterConnectionClosed
远端 exit: MINA close future → close(REMOTE_EOF)
网络黑洞: idle reaper 30m 兜底 → close(IDLE_TIMEOUT)
应用停机: DisposableBean.destroy() → 遍历 close(SERVER_SHUTDOWN) + Spring await 30s
kill -9: 进程死, 内核 close fd; 下次启动 TerminalSessionStartupCleaner 补 SERVER_CRASH

# 审计闭环 (任何原因结束)
MinaShellSession.close() → CAS state → releaseResources + state=CLOSED
  → SessionClosedListener.onClosed(reason, durationMs)
       → manager.dispatchClosed → AuditShellSessionListener.onClosed
            → TerminalAuditService.recordClosed
                 ├─ selectById 找到 → 改 endedAt/durationMs/endReason/commandCount → updateById
                 └─ 找不到 (CONNECT_FAILED 路径) → 补记 + startedAt 用 ms.getStartedAtMillis() (非 now)
```

## 基本 Happy Path（前端视角）

### 列表 / 详情（标准模式）

```
view onMounted → loadList() → api.pageXxx({ current, size }, filters)
                → rows/total 渲染 el-table + el-pagination
              → filter 变更 → reload()
              → 行内按钮 → api.actionXxx(rowId) → ElMessage.success → router.push 跳详情/任务
              → TaskDetailView onMounted → load() → 非终态 setInterval(load, 2000)
```

### 新建 / 编辑表单

```
v-model + Form rules → onSubmit() → api.createXxx(req) / api.updateXxx(id, req)
                      → ElMessage.success → emit('saved') / router.push 跳详情
                      → reload()
```

### 账号导入

```
下载模板 → 原生 <a download> 触发 Content-Disposition
上传     → el-upload beforeUpload 拦截 → 走自定义 axios + FormData → 返回 taskId
         → 任务列表展开行 → ImportTaskRows 拉 rows → 展示行级成功/覆盖/跳过/失败
（2026-10-13 后端模板加第 6 列「账号标签」可选列: 纯后端改动, 前端零代码变更, 行结果仍走 errorMessage）
```

### 任务子项与详情

```
TaskDetailView 加载子项:
  根据 opName 判断类型 (checkSsh/getExpireTime/resetExpiry → account; collectHostInfo → host; processStart/Stop/Restart → process)
  → listCheckItemsByTask(taskId, {current, size}, {success?, ip?, category?})
    或 listCollectItemsByTask(taskId, {current, size}, {success?, ip?, category?})
    或 listProcessOpItemsByTask(taskId, query)
  → 筛选栏: 状态(成功/失败) + IP关键字 + 失败分类(FailureCategory) → 查询/重置联动分页
  → 按 op 类别渲染差异化列 (账号类: IP/用户名/端口/结果摘要; 采集类: IP/结果摘要/错误; 进程类: 进程信息/结果)
  → 通用列: 状态/耗时/开始时间/分类

点 "详情" → openItemDetail(itemId) → 打开 ItemDetailDrawer
  → getCheckItem(itemId) / getCollectItem(itemId) / getProcessOpItem(itemId)  (单条详情含 commandLog)
  → 通用信息 (el-descriptions) + op 专属字段 (ID 可点击跳转) + resultData 递归扁平化 (中文标签) + 命令日志格式化
```

### 文件分发 (V22-V24)

```
列表页 /file-dist
  → 上传 Excel (可选填任务名称) → importFileDistExcel(file)  → 后端建 DRAFT 草稿 + 行集
  → 点任务名 → 详情页 /file-dist/:taskId
  → DRAFT 页点「预检」→ preflightFileDist(taskId)  → 后端逐台连接源/目标探事实, 结果标到行上
       (失败行 INVALID + fail_stage=PRECHECK; 目标同名行标 dst_exists 但不拦执行)
  → 预检后点「执行」→ 确认弹窗 (明示"将执行 N 行, 跳过 M 行无效行")
       → submitFileDist(taskId, confirmSkip=true)  → 后端 DRAFT→PENDING
       → worker 认领 → 双信号量准入 → 逐行执行 (RECHECK→…→TRANSFER→VERIFY→BACKUP→MOVE/UNPACK→POST_SHELL)
  → 详情页轮询 useFileDistPolling (2s, 一次拉任务+全量行集) → 行状态/阶段/传输量/速度实时刷新
       (速度 = 两次轮询字节差分, 前端算, 标"估算")
  → 点行看命令日志抽屉 (getFileDistRow → commandLog JSON)
  → 终态后「删除」清任务+行集
（不碰 /tasks/*: 自有 file_dist_task + file_dist_item 双表 + 自带 mini worker）
```


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 账号域（Controller / Service）：[`host-account.md`](../backend/host-account.md)
- 进程纳管 — CRUD 与状态机：[`process-managed.md`](../backend/process-managed.md)
- WebShell 交互式终端：[`terminal.md`](../backend/terminal.md)
