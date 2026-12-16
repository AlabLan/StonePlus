# Task 异步系统设计概述

> **代码位置**：`io.github.alablan.stoneplus.task`
> **职责**：通用异步任务的生命周期：提交 → PENDING → Worker 认领 → 执行 → 终态，含反压与重试 / 取消。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## Task 异步系统设计概述

> **目的**：把 op 的执行从"HTTP 同步等结果"变成"提交任务 → 异步 Worker 调度 → 轮询 / 取消 / 重试"，让所有运维 op 走同一条通道，便于追踪、反压、重试。

### 数据模型（1 + 3 张表）

- `task` — 任务级：`opName` / `status` / `configJson`（含 `@type`，多态反序列化用）/ `triggerType` / `triggerReason` / `operator` / `totalCount` / 终态统计 + progress / `retry_count` / `timeout_sec` / `scheduled_task_id`
- `account_check_item` — 账号检查子项（checkSsh / getExpireTime / resetExpiry 共用）：`taskId` / `accountId` / `hostId` / `success` / `category` / `resultData` / `commandLog` / `elapsedMs`
- `host_collect_item` — 主机采集子项（collectHostInfo）：`taskId` / `hostId` / `usedAccountId` / `success` / `category` / `resultData` / `commandLog` / `elapsedMs`
- `process_op_item` — 进程纳管子项（**v2：processStart / processStop / processRestart 共用**）：`taskId` / `opName` / `processId` / `hostId` / `ip` / `username` + `success` / `category` / `errorMessage` / `resultData` / `commandLog` / `elapsedMs` / `startedAt` / `finishedAt`
- **`systemd_op_item` — systemd 服务纳管子项（V10：systemdStart / systemdStop / systemdRestart / systemdStatusSync 共用）**：`taskId` / `opName` / `serviceId` (逻辑外键→systemd_service.id) / `hostId` / `ip` / `username` + `success` / `category` / `errorMessage` / `resultData` (e.g. `{"code":"START_OK","snapshot":{...}}`) / `commandLog` / `elapsedMs` / `startedAt` / `finishedAt`

### 任务生命周期

```
submit  → PENDING
         │
         ├─ Worker poll() + 反压检查 + claimRunning (CAS) → RUNNING
         │      │
         │      ├─ 取消检测（re-read）→ CANCELLED（提前 return）
         │      │
         │      ├─ pipeline.execute(op, config, ctx) → OperationSummary
         │      │      │
         │      │      └─ 每个 outcome 立刻调 ResultHandler.onSuccess / onFailure
         │      │
         │      ├─ TaskItemWriter.write (per-op item 表 batchInsert)
         │      ├─ deriveFinalStatus (SUCCESS / FAILED / PARTIAL)
         │      └─ markFinished
         │
         └─ 异常 → FAILED（带 error_message）
```

### 触发方式（3 条入口）

| 入口     | 触发方                                                                                                                                       | trigger_type              | operator                                                                                 |
| ------ | ----------------------------------------------------------------------------------------------------------------------------------------- | ------------------------- | ---------------------------------------------------------------------------------------- |
| 手动 API | `HostOperationController` / `AccountOperationController`（三段式 URL）/ `ProcessManagedController` start/stop/restart / `TaskController.retry` | MANUAL                    | **当前登录用户**（`OperatorUtils.currentUsername()`, SecurityContext 取 username, 无上下文兜底 system） |
| 业务编排   | `OpOrchestrationHelper.afterAccountChange` / `afterImport`                                                                                | MANUAL + reason 区分自动/手动语义 | system:*                                                                                 |
| 内部事件   | `TaskService.submitEvent`（保留扩展点）                                                                                                          | EVENT                     | `system:event`                                                                           |

### 关键机制

- **CAS 抢锁**：`taskMapper.claimRunning(taskId, startedAt)` 仅在 `status = PENDING` 时返回受影响行数 > 0 → 多 Worker / 多 JVM 实例安全。
- **取消语义**：仅 `PENDING / RUNNING` 可取消；`CANCELLED` 是终态；运行中已派发的 SSH 任务**不会被中断**（依赖 ssh 单台超时自然结束）。
- **重试**：`retry(id, operator)` 仅 `FAILED` 状态可重试；新建 task 复制 config + retry_count+1；超过 `max_retry` 拒绝。
- **反查**：per-op item 表（`account_check_item` / `host_collect_item`）各含 `findLatestTaskIdByXxx` 方法（JOIN task 表按 op_name 过滤），`TaskServiceImpl.findLatestTaskByTarget` 依次查两张表，实现"按 op + 业务 id 反查最近一次任务"。
- **配置注入**：`@type` 字段由 `TaskServiceImpl.serializeConfigWithType` 注入；`SshOperationConfigTypeIdResolver` 反向解析时用 op name 而不是类名（语义清晰）。
- **命令日志**：`LoggingSshConnection` 装饰器采集每条命令 I/O → `CommandRecord` 列表 → 序列化写入 item 表 `command_log` JSON 列。
- **测试注意**：`application-test.yml` 默认 `scheduler-enabled: false`——不要让 Spring 启动后自动 poll PENDING；需要 Worker 行为的 IT 用 `@TestPropertySource(properties = "stone-plus.task.worker.scheduler-enabled=true")` 显式开。同一 JVM 多个 Spring context 共存时，各自 Worker 会互相抢 PENDING task，污染反压测试。

### 详细去看

- Worker：`task/worker/GenericTaskWorker.java`
- 提交 / 取消 / 重试 / 反查：`task/service/impl/TaskServiceImpl.java`
- 反压：`task/worker/BackpressureDecider.java`
- 实体：`task/entity/Task.java` + `AccountCheckItem.java`（checkSsh / getExpireTime / resetExpiry 共用）+ `HostCollectItem.java` + `ProcessOpItem.java`（v2，processStart/Stop/Restart 共用）
- Item 写入 SPI：`ssh/core/TaskItemWriter.java` → `host/ops/AccountCheckItemWriter.java`（checkSsh / getExpireTime / resetExpiry 共用，写 `account_check_item` 表）+ `host/ops/collecthostinfo/HostCollectItemWriter.java`（写 `host_collect_item` 表）+ `process/ops/ProcessOpItemWriter.java`（v2，processStart/Stop/Restart 共用，写 `process_op_item` 表）+ **`systemd/ops/SystemdOpItemWriter.java`（V10，systemdStart/Stop/Restart/StatusSync 共用，写 `systemd_op_item` 表）**
- 命令日志：`ssh/core/LoggingSshConnection.java` + `ssh/core/CommandRecord.java`


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 异步任务与定时调度：[`task-schedule.md`](../backend/task-schedule.md)
- SSH Pipeline 设计概述：[`ssh-pipeline.md`](ssh-pipeline.md)
