# 服务重启（独立功能）— `restart/`

> **代码位置**：`io.github.alablan.stoneplus.restart`（controller / service / entity / mapper / enums / dto / worker）
> **职责**：独立的服务重启功能——发版重启段（STOP→START→VERIFY）的裁剪复刻，无制品库/落位/备份/回滚/分发。用户选服务集 → 选范围 → 生成重启单 → 一键重启。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。完整设计看 `docs/SPEC_RESTART.md`。

---

## 域边界（为什么是复刻而不是复用）

- **发版重启段三阶段本身就是独立执行器**：发版难的部分（落位解析/备份/I12 补偿/回滚/两段分发）重启全部不需要。发版域只留两个接触点：`ReleaseRowSignals`（public 化，3 个关键字）与 `ProcessRestartSteps`（公共组件，见下）。
- **依赖方向**：`restart/` → `release/`（重启是发版重启段的子集），无循环。发版其余代码零改动。

| 文件 | 作用 |
|---|---|
| `restart/service/RestartTaskService.java` | 生命周期：创建（范围冻结复用发版 `ReleaseScopeResolver`——bound=true+ENABLED、CUSTOM 越界 30_166、空 30_165、超上限 30_167 同号复用）/ **I3-R 双向互斥**（同 serviceId：重启↔重启、重启↔发版在途单 → 30_181；**创建与开始双时点校验**）/ 服务集×集群自动分批（未分组收留末批，同发版）/ 删除（终态）/ 取消（RUNNING 单 flag 置位，行在阶段边界抛 RowCancelled）。item 的 hostId/ip/username/accountId/processId 在创建时从 ScopeInstance 冻结（重启单与发版行同款快照语义） |
| `restart/service/RestartExecuteService.java` | **单段协调 harness**：DRAFT → RUNNING → 终态（无 current_phase 无两段衔接）。批循环（单元间并行 + 批内滚动，同发版）→ 汇总 SUCCESS/PARTIAL/FAILED。**复用发版三池** `releaseExecutor`/`releaseLauncherExecutor`/`releaseBatchExecutor`（@Qualifier 手写构造器——Lombok 不复制 @Qualifier 的实证坑）+ 双反压 + 三层取消，全部照发版。喂行状态门 = 只喂 PENDING（重启无 DISTRIBUTED 静止态） |
| `restart/service/RestartRowRunner.java` | **重启行执行器**（类名 Runner 避让发版 `RestartRowExecutor` 的 bean 名冲突——两个类曾同名导致 IT 上下文加载失败）：STOP → START → VERIFY → SUCCESS。三阶段执行体委托 `ProcessRestartSteps`，本类只留重启域编排（复核装载/状态门收口/行终态写库）。策略原值就地解析：force = `stopMode==FORCE`、observeSeconds = 单级值回退全局、probes = 单级值(&gt;0)回退全局。**信号收口映射**：公共组件抛 `RowFail(ReleaseItemStage)`，本类 `fromReleaseStage/toReleaseStage` 同名映射落 `fail_stage`（RestartItemStage 与 ReleaseItemStage 枚举常量名一一对应：STOP/START/VERIFY） |
| `restart/service/RestartRunContext.java` | 单次执行共享上下文（deadline/cancelled/inflight/主机许可表），镜像发版 |
| `restart/worker/RestartStartupCleaner.java` | ApplicationRunner 崩溃恢复：RUNNING 单回 DRAFT + 行回 PENDING + 批回 PENDING。**靠状态门自愈**（无补分发）：已 STOPPED 实例重跑时 STOP no-op 直达 START；已 ACTIVE 实例 START no-op 直达 VERIFY |
| `restart/service/RestartRowRunner.StageTimeline` | 行内阶段时间线（stage_states_json），镜像 `ReleaseRowSupport.StageTimeline`。**Jackson 序列化走 public 字段（无 getter）——Entry 三字段必须 public**（发版实证坑）；行终态 finally 里 `stageStatesJson` 置 null 防 MP 非空更新覆盖回写（同款防御） |
| `restart/entity/` + `restart/mapper/` | V39 三表（restart_task/batch/item）。**task 砍**：artifact_id/kind/rollback 链/current_phase；**item 砍**：placement/resolved/备份/快照/from-to 版本链全部列。乐观锁 version 同发版基类 |
| `restart/controller/RestartController.java` | `/restart/*` 类级 `restart:view`，写方法 `restart:operate`（同发版 Topo 款） |
| `release/service/ProcessRestartSteps.java`（发版域，共用） | **进程重启三步公共组件**（2026-11-26 第二步抽取）：stopPhase/startPhase/verifyPhase 从发版 `RestartRowExecutor` **机械搬移**，参数原始值化（itemId/force/observeSeconds/probes/failSuffix）消掉 ReleaseTask/RestartTask 实体分叉，**逻辑零改动**。verify 的 `failSuffix` 消文案分叉（发版传「 — 文件已落位, 可回滚 (§10)」，重启传空串）。发版 `RestartRowExecutor` 改委托 + `loadProcessById` 辅助；行为不变由 RestartRowExecutorTest（4 直驱单测，I12 补偿测试不碰三方法）+ ReleaseTaskApiIT + SmokeIT 回归兜底 |

### 契约与坑

- **互斥语义（I3-R）**：同服务集「重启单在途」与「发布单在途」互斥——STOP/START 会互相污染（hostConcurrency 放宽后文档警告的时序）。实现 = 创建门多查一张 release_task 在途记录 + 开始时再查一次（双时点），30_181。
- **对已停止实例重启 = 只启动**：STOP 状态门（`ProcessBatchSupport.STOP_CANDIDATES`）天然处理，非候选态 no-op 跳过记日志。
- **滚动间隔的粒度 = 实例, 不是机器（2026-11-29 核实）**：`restart_item` 一行 = 一个**实例**（= 一个纳管进程，`uk(task_id, process_id)`），批内滚动是**逐行**推进 —— 同一台机器上跑同一服务集的多个实例（不同 deploy_path/端口）是**多行**，间隔逐实例各算一次。前端措辞必须说「每个实例」，说「每台机器」会让人低估整单耗时（3 个实例同机 + 60s = 180s 而非 60s）。`host-concurrency`（每台主机同时执行的行数，默认 2）正是为「同机多行」而设。
- **错误码 30_180~30_183**：档位越界 / 互斥 / 范围（复用发版 30_165~30_167）/ 取消态。ResultCode 已同步。
- **权限点 43**：`restart:view`/`restart:operate` 进 PermissionCatalog（41→43，**规模断言同步改**——PermissionSeedMatrixIT 的 catalog/并集/角色期望全部 +2）与 BuiltinRoles（OPS_READONLY 补 view；SERVICE_OPERATOR/FULL_OPERATOR 补双点）。
- **ReleaseRowSignals public 化**（2026-11-26）：类 + `RowFail` + `RowCancelled` + `sleepPublic` 四处加 `public`，发版行为不变（纯可见性）。restart 不另设异常族——RowFail.stage() 的 name() 与 RestartItemStage 同名对齐。
- **测试**：`it/release/RestartTaskApiIT`（7 用例：全链 SUCCESS / 双向互斥 / 档位校验 / 失败重按续跑 / 崩溃恢复 / RBAC / 取消门），复用 `ReleaseMockRemote`（2026-11-26 给 mock 补了命令记录累积——原 mock `drainRecords` 恒空表，命令日志收集不到记录；发版 IT 同受益）。IT 自身教训：**重按续跑用例复位行和单时必须连批复位回 PENDING**——协调者按 batch.status=PENDING 喂批，漏批复位 = FAILED 批被跳过假红。
