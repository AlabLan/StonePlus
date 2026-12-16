# 服务发版 — `release/`

> **代码位置**：`io.github.alablan.stoneplus.release`（controller / service / placement / support / entity / mapper / enums / option / dto）
> **职责**：版本化制品库 + 无状态落位试算（第二阶段 BA2 已交付）；发布单生命周期与执行引擎（BA3/BA4）复用本域的解析核心、范围解析、快照形状与回滚判定。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。完整设计看 `docs/SPEC_RELEASE_ROLLBACK.md`。

---

## `release/` — 服务发版与回滚 (SPEC_RELEASE_ROLLBACK, V36 四表)

> **本阶段边界**：4 个端点（`POST/GET/DELETE /release/artifacts*` + `POST /release/preview/resolve`）+ 纯函数域。`ReleaseController` 不含 task 端点 —— BA4 在同一 Controller 续挂。
> **回滚 = 机械回放**（2026-11-27 重写）：`kind=ROLLBACK` 发布单复用正向引擎的 STOP/START/VERIFY；落位走 `replaceByManifest` 两账逆放。候选判定纯函数已就位（`RollbackCandidates`）。

| 文件 | 作用 |
|---|---|
| `release/support/ArtifactVersionNames.java` | **纯函数**: baseName（剥版本比对键）/ isClassConflict（同扩展名 + 基名相等或连字符前缀同族 → 类冲突，`log4j-core` vs `log4j-core-jdk8` 判得出），coExistWarn 共存检测用。**derivePattern 已删（2026-11-25 DESIGN D6）** — pattern 缺省 = 新包名精确匹配，不再推导 |
| `release/placement/PlacementSpec.java` + `PlacementSpecValidator.java` | 落位计划 record **单值化（2026-11-25 DESIGN D2）**：`(String targetDir, List<FilePlacement> files)`（无 fileName/action；`ofDir()` 工厂，targetDir trim 空归 null）；`FilePlacement(artifactFile, targetDir, patterns, confirmedFiles)`。Validator 双入口：`validateRequired`（probe/创建门 — targetDir 缺失 → **10_001「请先填写落位目录」**）/ `validateOptional`（回滚 RESTORE 行 / listDirs 逐目录，允许 null）。规则：targetDir 禁 `..` 段/双斜杠/内嵌 `.` 段（整条 `.` = deploy_path 根合法，绝对路径原样使用）；pattern 禁裸 `*`/绝对路径/含 `/`。`checkTargetDirSyntax`/`checkPatternSyntax` 是不抛版本的规则出口，PlacementOverrides 共用防漂移。试算/probe/冻结/行执行器共用一道门 |
| `release/placement/PlacementResolver.java` + `ResolvedFile.java`/`ResolvedFiles.java` | **解析纯核心**（preview/probe 与行执行器 RESOLVE 共用；**2026-11-25 去候选去兜底**）：单值 `joinDir(deployPath, targetDir)`（文件级 targetDir 优先 = 逐实例覆盖冻结载体，null/blank 回退 deployPath）；**目录不存在 → unresolved「落位目录不存在」**（不 mkdir、不按 D8 当新增）、读不了 → unresolved「落位目录无法读取」；零命中 = 新增（EXPLICIT）；命中 ≥2 无确认 → multiHit；**confirmedFiles 名字集合全等校验（D9）** — 缺一即 unresolved 点名缺失项（不再「任一命中即选定」）；`TargetDirSource` 收窄 `{EXPLICIT, NONE}`（CANDIDATE/FIND 删）。**`probeRow(spec, input, probe, depth, patterns, cache)`** 封装三件事（DirProbe + resolved + findHits/findTruncated）供 probe 端点；find stdout 2000 行硬上限、命中 50 条截断；**`newCache(probe)` 工厂**（`PlacementCache` 接口，实现包级私有不外泄 — 一次 statDir 全行共享 + `cachedEntry`/`statFile` 兜底）。RESTORE_MANIFEST 进不来（IllegalArgumentException，走恢复清单专用解析） |
| `release/placement/PlacementOverrides.java`（2026-11-25 新增） | **逐实例目录覆盖纯函数收口**（create/probe/resolveRow 三处共用防漂移）：中立 record `InstanceOverride`/`FileOverride`/`Conflict`（不依赖 dto）；`validateConsistency(confirms, globalDir)` — 生效目录 = `coalesce(file.targetDir, globalDir)` **全等比对**（混合 null/覆盖 = 同机文件落两目录 → 冲突点名）+ 目录/pattern 语法校验（补 confirms 通道绕过 Validator 的缺口）；`merge(base, overrides, multiHitConfirmed)` — 覆盖值非空才生效、confirmedFiles 须 multiHitConfirmed=true 且非空，语法违例抛 10_001 |
| `release/placement/PlacementCache.java`（2026-11-25 新增） | probe 端点的探测缓存接口：`statDir` / `cachedEntry(dirPath, fileName)` / `cachedDirs()`；`PlacementResolver.newCache(probe)` 工厂，实现 `DirCache` 包级私有 — probe 全行只 statDir 一次，逐文件命中条目从缓存取，缺失才 `statFile` 兜底 |
| `release/placement/PlacementProbe.java` | **transport seam**（statDir/findFiles + 2026-11-25 增 **`statFile(absPath)`**：EntryMeta 或 null = 不存在/异常）— 纯单测用内存假实现，生产侧 `TransportPlacementProbe` 包一条 `RemoteFileTransport`。DirSnapshot 契约：`exists=true, entries=null` = 存在但读不了（与不存在区分） |
| `release/support/RollbackCandidates.java` | **回滚候选判定**（机械回放语义, BA4 回滚单生成与 FE 确认页共用）：SUCCESS → 有账本（backup_manifest 或 after_snapshot 至少一者非空）即候选；FAILED 且 fail_stage∈{REPLACE,START,VERIFY} → 候选（尽力回放幂等无害）；fail_stage∈{RESOLVE,TRANSFER,STOP,BACKUP} → 排除（I6 文件未动; BACKUP 只写备份根目标文件未动）；SKIPPED/CANCELLED/PENDING/RUNNING → 排除。判定输入只有 行状态+failStage+hasLedger — **与 from 制品是否有文件无关**（回滚不重传制品包） |
| `release/support/ReleaseSnapshots.java` | **JSON 形状单一真相源**（BA3 按此写库）：`FileEntry(path, name, size, mtimeMillis)` 供 `after_snapshot_json`（验账基线）与 `backup_manifest_json`（D8 原名记账）；parse 对坏 JSON/空返回 null（按无基线处理）。mtime 统一毫秒（远端 stat 秒 ×1000） |
| `release/service/ArtifactService.java` | 上传（DigestInputStream 随流 sha256 单遍双消费；布局 `{storePath}/{serviceId}/{artifactId}/{fileName}`，IdWorker 落库前发号）/ 分页（**domainId 域切片含 NONE=未归属** — 域经 `topo_service.domain_id` 派生反查 serviceId 集合 IN 过滤，空集直接空页；status 服务端过滤；orderBy 仅白名单 createTime asc 可切，默认倒序 + id 雪花 tiebreaker；excess 派生标记：每服务按入库序排名 ≥ keepVersions，纯提示不自动删；**serviceName/domainName 批量反查填充，manifestJson 仅详情端点带**）/ 详情 `detail()`（完整 manifest + `countActiveByArtifactId`/`countSuccessByToArtifact` 双引用计数 = I9 删除拦截透明化）/ 删除（I9 双拦截：`countActiveByArtifactId` 在途单 + `countSuccessByToArtifact` 当前版本 → 30_162；落盘文件删失败仅 warn）。**uk 撞号影子转正 I8：同 id 补文件四件套 source→UPLOADED，不新开行** |
| `release/service/ReleasePreviewService.java` | 无状态试算/探测编排（镜像 FileDistPreflightService 线程模型：整体同步 / 行级并发投 sshExecutor / 同身份 ReentrantLock + 懒建连接合并 / 行级 catch → unresolved 不拖整体；finally 统一 close）。**手写构造器放 @Qualifier("sshExecutor")（Lombok 不复制，file-dist 实证坑）**。I4 验账基线：selectLatestSuccessByProcessId → after_snapshot。**`probe()`（2026-11-25 D11 统一探测三合一）**：validateRequired → requireFinalizedUsable → scope 解析 → derivePlacements 补缺省 → `probePatterns()`（**isEmpty → [artifactFile] 显式映射后取各文件并集** = 侦察过滤式）→ `PlacementOverrides.validateConsistency`（冲突实例写 conflictsByPid，不发远端、DirProbe(exists=false)+整行 unresolved，**不整体 400**）→ 行级并发 `PlacementOverrides.merge` 冻结 + 锁内 `probeRow`；`mode=FIND_ONLY` 只回 findHits；出参 `ReleaseProbeVO{items, groups, probedAt}`。`listDirs`/`resolve` 保留（IT 与既有调用方），listDirs 契约 targetDirs[] 不变（内部逐目录单值 Spec + validateOptional） |
| `release/service/ReleaseScopeResolver.java` | §5.1 三档范围：数据源 `ITopologyService.pageInstances`（bound=true + ENABLED 强制）；CUSTOM 越界 = 差集点名 → 30_166（不静默裁剪）；空 → 30_165；> maxItems → 30_166。输出 `ScopeInstance`（补 hostId/accountId — pageInstances 投影不含，ProcessManagedMapper.selectBatchIds 一次批量） |
| `release/controller/ReleaseController.java` | `/release/*` 类级 `release:view`，写方法 `release:operate`（TopoClusterController 同款）；`GET /artifacts/{id}` 详情（2026-11-24）；**`POST /preview/probe` 统一探测（2026-11-25 D11）** |
| `release/dto/ReleasePreviewProbeRequest.java` / `ReleaseProbeVO.java`（2026-11-25 新增） | probe 入/出参：`{serviceId, scope, artifactId, placementDraft, confirms(复用 InstanceConfirm = 逐实例 targetDir 覆盖载体), mode: FULL|FIND_ONLY}` → `{items: [{processId..., dir: DirProbe, resolved, findHits: ProbeFileHit(absPath/relDir/name/size/mtimeMillis), findTruncated}], groups, probedAt}`。Item 显式 `@Schema(name="ReleaseProbeItem")` 防裸名撞 springdoc 组件名；groups FIND_ONLY 返回空不是 null |
| `release/mapper/ReleaseItemMapper.java` / `ReleaseTaskMapper.java` | BA1 建；BA2 补 `countSuccessByToArtifact`（I4 派生删除拦截）/ `countActiveByArtifactId`（在途单引用拦截） |
| `release/option/ReleaseArtifactOptionProvider.java` | options 通道 type=`release-artifact`（filters: serviceId/keyword）；影子制品照常产出（attrs.source 可辨），「不可选来发版」是前端禁选+后端 30_170，不是通道层过滤 |

### 契约与坑

- **VO 序列化**：`ResolvedPlacement` 直接进 HTTP 出参与 `release_item.resolved_json` — 字段名即契约（BA3 解析 resolved_json / 前端 gen:api 都按它来）。
- **tar.gz manifest = null（本阶段偏差）**：平台无 tar 流解析依赖（commons-compress 不在 pom、hutool 不含 tar），单文件包 manifest 自描述（`type=SINGLE_FILE`，files[].name = 制品名）；解包制品的共存检测降级为「按制品文件名判族」。引入解包依赖时补。
- **上传撞号双分支**：存量 source=UPLOADED → 30_161；影子（DISCOVERED/MANUAL）→ 转正（同 id）。转正后同版本再传 → 30_161。
- **删除只拦在途与当前版本**（SPEC I9 逐字）：DRAFT/终态单引用不拦 — DRAFT 可删，删制品后其 submit 会因制品缺失失败（30_160），属已知权衡。
- **滚动间隔的粒度 = 实例, 不是机器（2026-11-29 核实）**：`release_item` 一行 = 一个**实例**（= 一个纳管进程，`uk(release_id, process_id)`）；批内滚动是**逐行**推进 —— 同一台机器上跑同一服务集的多个实例（不同 deploy_path/端口）是**多行**，间隔逐实例各算一次。同机多行正是 `host-concurrency`（每台主机同时执行的行数，默认 2）存在的原因。措辞说「每台机器」会让人低估整单耗时。
- **错误码段 30_160~30_170 全部已占**（ResultCode）；行级错误分类枚举 `ReleaseErrorCategory` 独立于 FileDist。
- **测试**：纯函数单测在 `src/test/java/.../release/{support,placement}/`（输入是元数据不是连接）；IT 在 `src/test/java/.../it/release/`——preview IT 用 `@TestConfiguration` mock `RemoteFileTransportFactory`（**Mockito inline 桩 final 类**；stub DirEntry 必须 `attrs.perms(0100000|0644)` — **MINA `isRegularFile()` 判 Unix 权限位不是 type 字段**；stub 已抛异常的 mock 方法用 doReturn 风格防二次触发）。

---

## 执行引擎（BA3，`release/service/` + `release/worker/` + `release/support/`）

> 行管线 7 步 + 批循环 harness，镜像 `distribution/` 全家桶（FileDistExecuteService/RowExecutor/Worker/StartupCleaner 逐条对应）。SPEC §6/§7。

| 文件 | 作用 |
|---|---|
| `release/service/RestartRowExecutor.java` | **重启行执行器**（v2 两段第二段）— STOP(红线 I6) → BACKUP(逐文件 cp -p 原名记账) → REPLACE(逐文件 mv tmp→目标名; 多文件失败走 I12 行内补偿) → START(D13) → VERIFY(probe×N) → SUCCESS。**stopPhase/startPhase/verifyPhase 已抽到公共组件 `ProcessRestartSteps`（2026-11-26，独立重启域共用）——本类改委托调用，策略原值（force/observe/probes/回滚文案）就地解析；`loadProcessById` 亦走该组件**。**`replaceOne` 的 `mkdir -p -- targetDir` 已删（2026-11-25 DESIGN D3）** — 目录不存在 RESOLVE 已阻断；执行期目录消失 → mv 自然失败 `REPLACE_FAILED` 不掩盖；`replaceByManifest` 的 mkdir 保留（回滚恢复路径）。I12 补偿按 `fr.willBackupNames`（命中旧名）配对备份，**不是** artifactFile 新名（版本改名必失配 → 半新半旧，评审 P0 已修）；FAILED 行补偿后 `after_snapshot_json` 置 null 交下次 RESOLVE 重探；`replaceAllWithCompensation` 包级可见供单测直驱 |
| `release/service/DistributionRowExecutor.java` | **分发行执行器**（v2 两段第一段）— RESOLVE(逐文件落位解析) → TRANSFER(逐文件 tmp+sha256 对库校验) → 行置 DISTRIBUTED(待重启静止态)。**RESTORE 行短路**: toArtifactId=null 且 placement 文件名 `restore` → 直接置 DISTRIBUTED 跳过传输（回滚单 B 档行无文件可传，走到 loadArtifact 必炸） |
| `release/service/ReleaseExecuteService.java` | **两段协调 harness**（v2: 分发段 + 重启段，手动触发无 Worker）：`coordinate()` 按 task.current_phase 分流（claim SQL 同步置 phase — **CAS 与 phase 必须同一 UPDATE**）；分发段全行并行→全 DISTRIBUTED 收口（有失败回 DRAFT 可重分发）；重启段批循环（单元间并行 + 批内滚动）→ 汇总。**批任务投 `releaseBatchExecutor` 独立池（评审 P0：与 launcher 池分离，协调者占 launcher 线程 join 等批，同池会饥饿/拒绝 → 健康单误判失败 + 孤儿 RUNNING 批）**；launcher 拒绝 fallback 只 `resetSingleTo` 单条回退，**绝不调 `resetDistributingTasks()`**（无 id 条件会打回别的服务集在途单）。**两段喂行状态门**：分发段只喂 PENDING；重启段喂 PENDING+DISTRIBUTED（漏 DISTRIBUTED = 批内零行直接 DONE，行被 summarize 兜底误标 TIMEOUT）；**重启段喂批前对 PENDING 行先补分发**（`redistributePendingRows`，2026-11-25）：崩溃恢复复位的行 tmp 可能已被 REPLACE 的 mv 消费，不重传必在 REPLACE 二次失败死循环；补分发幂等（tmp 指纹短路/RESTORE 短路），有补分发行时 `taskBudgetFor` 须 withTransfer=true；`taskBudgetFor` 同样按 PENDING+DISTRIBUTED 计价。分发 `distribute()` CAS 后复位 FAILED 行（幂等重入不死循环）；回滚单分发成功后自动接续 restart。双信号量准入（主机 Semaphore(hostConcurrency，2026-11-26 由硬编码 1 提为配置，默认 2 同机限流 → 全局 threadPoolSize，默认 10）、三层取消。**无停等态（2026-11-25 简化）**：批内失败不暂停直接落 PARTIAL/FAILED 终态，proceed/retryFailed 端点与 WAIT_GATE/PAUSED 已删，失败处置 = 回滚或重建单 |
| `release/service/ReleaseSshConnector.java` | ssh 通道建连 seam（凭据 CredentialProvider 现查现解 + JschSshConnection + LoggingSshConnection 包装）— 独立组件是测试红线「mock SshConnection 禁连真机」的落点 |
| `release/service/ReleaseRunContext.java` | 单次执行共享上下文（deadline/cancelled/inflight/主机许可表）；checkCancel 在阶段边界抛 RowCancelled |
| `release/support/ReleaseCommandLog.java` | 行命令日志收集器（DistCommandLog 同构：USER 脱敏 / PLATFORM 不脱敏 / 8KB 尾截断 / 行终态一次性 toJson）。**两阶段续写（2026-11-26）**：`continuingFrom(existingJson)` 从分发段已写 JSON 载入后续写，行终态写回 = 分发+重启完整历史同时保留（此前重启段 new 覆盖、分发段日志丢失）；USER 条目首次写入已脱敏、载入不再二次脱敏；崩溃恢复重入会重复追加前段，命令日志只增不改可接受 |
| `release/support/ReleaseTimeBudget.java` | §6.4 公式逐字：rowBudget=max(rowTimeout, hash+transfer+stop+start+verify 分段和)、taskBudget=max(taskTimeout, Σ行/lanes×1.5)、hashBudget=max(probeTimeout, size/hashReadSpeed)；停止/启动窗口取 `stone-plus.process.*` 不新增键；行级/任务级各带 `stopObserveSecondsOverride` 重载（单级观察窗覆盖计价，空=跟随配置） |
| `release/support/ReleaseStopPolicy.java` | **纯函数**: 发布单级停止策略回退真相源 — `isForce(task)`（FORCE=true，NULL/GRACEFUL=优雅）/ `effectiveReviveWatchSeconds(task, proc)`（单级非空优先，NULL 回退 `stop-revive-watch-seconds`；2026-11-27 由 effectiveObserveSeconds 改名）；执行器 STOP 与时间预算共用，防规则漂移 |
| `release/support/ReleaseOutcomeMapping.java` | StopOutcome 六态映射（STOPPED/ALREADY_DEAD→继续；ALIVE→STOP_FAILED；REBIND/DRIFT_MULTI/UNVERIFIABLE→STOP_VERIFY_FAILED，红线 I6）+ start data.code 映射（MATCH_ACTIVE→继续；PRE_MATCH_READY→START_PRE_MATCH_OCCUPIED，红线 D13；MATCH_MULTI→START_AMBIGUOUS；NO_MATCH_TIMEOUT→START_FAILED；TaskResult.fail→TIMEOUT/START_FAILED 按 FailureCategory 分派） |
| `release/support/ReleasePaths.java` | 命名族 `.stoneplus-rel-tmp.{itemId}` / 备份根 `{deploy_path}/.stoneplus-rel-bak/{itemId}` / 整目录标记 `.stoneplus-rel-bak.{itemId}.{ts}`（targetDir 同层兄弟 — 目录被 mv 时不能落自己肚子里）；与 file-dist 命名族互不相交 |
| `release/worker/ReleaseStartupCleaner.java` | ApplicationRunner 三段重置，**顺序红线：行(先)→批(次)→单(后)**（DISTRIBUTING 单回 DRAFT 重新分发，RESTARTING 单回 DISTRIBUTED 等人工重启）；行级续跑靠幂等（tmp 指纹短路传输 / 备份同名条目跳过） |
| `release/placement/TransportPlacementProbe.java` | BA2 从 ReleasePreviewService 内部类提为顶层（BA3 RESOLVE 跨包复用），行为不变 |

### 执行引擎契约与坑（BA3 补）

- **process 状态持久化照单条 op**：stop 六态 → `{STOPPED,ALREADY_DEAD}`→`applyStopResult`（STOPPED+清 main_pid）/ ALIVE→`applyStopFailure`（FAILED+保留 main_pid）/ REBIND/DRIFT_MULTI/UNVERIFIABLE→`applyStopVerifiedFailed`（保持 ACTIVE）；start 四分支 → MATCH_ACTIVE→`applyStartAutoBind`（ACTIVE+绑 PID）/ PRE_MATCH_READY→`applyStartResult(READY)` / MATCH_MULTI→DRAFT / NO_MATCH_TIMEOUT→FAILED / TaskResult.fail→`applyStartFailure`。直接调 `IProcessManagedService` apply 方法（乐观锁在 Service 内）。
- **backup_manifest_json 形状（BA3 对 `ReleaseSnapshots.FileEntry` 的补充）**：核心 4 字段不变，追加 `bakPath`（备份文件目标机绝对路径，恢复直接 cp 回）与 `sha256`（备份指纹，回滚 RESOLVE 抽验 ≤3 个；after_snapshot 中恒 null）。`size=-1` 标记目录条目（UNPACK_CLEAN 整目录换，恢复走 mv）。
- **UNPACK_OVERWRITE 落位实现偏差**：SPEC 写「整体 mv 落位」，但 POSIX mv 目录到已存在目录是"移入"非"覆盖合并"，与「解包覆盖不清旧文件」矛盾 — 实现为 `cp -a 暂存/. targetDir/`（交集已在 BACKUP 备份）。暂存解包在 BACKUP 步完成（交集备份需要解包清单），UNPACK_CLEAN 同样先解包（落位要 mv 产物）。
- **幂等三保险**：tmp 已存在且 sha256 对 → 跳过传输；备份根同名条目 → 跳过 cp（重跑 RESOLVE 命中的"旧文件"可能已是上次落位的新文件，覆盖备份会毁掉真备份）；UNPACK_CLEAN manifest 已有目录条目 → 跳过备份（否则会把新目录当旧目录 mv 走）。
- **批 FAILED 状态必须落**：批内有失败行收口即标 FAILED 而非 DONE（单级 summarize 据此判 PARTIAL/FAILED；崩溃恢复重按重启也依赖批状态判定断点续跑）。
- **两段衔接三坑（2026-11-23 实证，v1→v2 改造全踩过）**：① 重启段 runBatch 按 PENDING 过滤漏掉 DISTRIBUTED 行 → 批内零行 DONE + summarize 兜底误标「发布单已结束」；② 重启执行器 finally `updateById` 把快照对象的旧 `stage_states_json` 回写覆盖 timeline flush — 快照带出的旧列值必须 `setStageStatesJson(null)`（MP 非空更新）；③ 两段各自独立 StageTimeline 整列覆盖写会互相抹掉 — 重启段构造时**预载前段 json**（`StageTimeline(itemId, mapper, initialJson)`）；④ `StageTimeline.Entry` 字段必须 public（无 getter，Jackson 默认只序列化 public 字段，package-private 产出 `"{}"` 静默）。
- **回滚单事务内不驱动**：`rollback()` 是 @Transactional，事务内 distribute → 协调者线程读不到未提交行（fresh=null 或状态错）静默退出 — Controller 层事务提交后调 `taskService.distribute(rollbackId)`（dispatchCoordinate 已带 warn 日志可观测）。
- **回滚 = 机械回放（2026-11-27 重写, 替代旧「ARTIFACT 反向发版/RESTORE 双档」）**：全部行按源行两份账逆放——`backup_manifest_json`（被覆盖旧文件 cp -p bakPath→原名）+ `after_snapshot_json`（name ∉ manifest names 的本次新文件 rm -f）——名字来自账本, **与包内文件命名无关, 多文件天然支持**; 不重传制品包/不再备份/无 pattern。判据 = 回滚行 placementJson 单文件名 `restore` → 分发段短路 DISTRIBUTED（免传输）。**回滚单禁止再回滚**（回滚行账本方向是「回滚前」, `rollback()` 对 kind=ROLLBACK 直接 30_164）。备份 bakPath 缺失 → 行 FAILED 点名 + 向导重发提示, 不静默降级。⚠️ 删除侧不能用 `e.directory()` 过滤 after_snapshot 条目 — 正向 after_snapshot 以 size=-1 占位会被误判目录全跳过（实证）。候选分界: FAILED@BACKUP 不可回滚（目标文件未动）。
- **~~回滚行 artifactFile 换 from 包名~~（已删）**：旧实现按 `app-{version}.jar` 硬拼 + patterns 对称沿用, 前提「上传端点固定 {version}.jar」是 v1 结论 — v2 `addFile` 保留原始文件名, 前提失效 → 命名不巧合即「包清单缺少文件」必炸 + 多文件半新半旧 + multiHit 死锁, 已随机械回放重写移除。
- **停等态已删（2026-11-25）**：协调者 finally 无条件 summarize（取消也走 deriveFinalStatus→CANCELLED）；原 WAIT_GATE/PAUSED 分流逻辑不复存在。
- **取消三层**：CAS task cancel（三在途态）→ ctx.cancelled + interrupt 在途 → cancelPendingRows + 未跑批整批 SKIPPED。
- **I12 补偿配对键 = 命中旧名（评审 P0，2026-11-24 修）**：BACKUP 记 `hitName`、落位记 `artifactFile`，版本改名 `app-1.0.jar→app-2.0.jar` 时按 `name` 配对必然失配 → 旧文件未恢复 + 新文件残留 = 半新半旧。修法=`PlacedForCompensation(newPath, newName, hitNames, targetDir)` 每个落位文件记自己的 willBackupNames，补偿时 `rm -f 新名` + 按 hitName 找备份 `cp -p 回原名`；零命中新增只删不恢复；FAILED 行 `after_snapshot_json=null`。单测 `RestartRowExecutorTest` 直驱包级 `replaceAllWithCompensation` + 内存命令断言行序列（禁连真机）。
- **launcher/批池分离（评审 P0，2026-11-24 修）**：`releaseBatchExecutor`（ThreadPoolConfig，size=launcherPoolSize，queue=max(16,size*4)）专供 `coordinateRestart` 的 `supplyAsync(runBatch)`；协调者占 launcher 线程 `allOf.join` 等批，同池会自锁 + RejectedExecutionException 被 catch(RuntimeException) 兜底误判健康单 + 孤儿 RUNNING 批。smoke IT 断两池 `isNotSameAs`。
- **launcher 拒绝 fallback 只回退本单（评审 P0，2026-11-24 修）**：删 `resetDistributingTasks()` 全局调用（SQL 无 id 条件打回别的服务集在途单 → 那些单 finishDistributing CAS 返回 0 卡死），保留 `resetSingleTo(releaseId, target)`。
- **分发幂等重入复位 FAILED 行（评审 P0，2026-11-24 修）**：`distribute()` CAS 后调 `itemMapper.resetFailedRows(releaseId)` — 否则协调者只跑 PENDING 跳过 FAILED 行，收口仍判失败再回 DRAFT = 死循环。
- **回滚单自动 distribute→restart（评审 P0，2026-11-24 修）**：`coordinateDistribution` 返回 boolean，`coordinate()` 里分发成功且 `kind=ROLLBACK` 时调 `restart()` 接续（当前 coord 返回后新协调者排队，activeRuns 已由分发 finally 清掉）。Controller 只调 distribute。IT 等源单 `rolled_back_by` 回填作完成信号（summarize 里 markFinished 先于 backfill，只等回滚单终态有竞态）。
- **分发段 stage/快照清理（评审 P1，2026-11-24 修）**：分发成功调 `itemMapper.markDistributed(id)` 显式清 DB `stage`（MP NOT_NULL 下内存 setStage(null) 被跳过 → 残留 TRANSFER）；finally 加 `item.setStageStatesJson(null)`（与重启段同坑，防重分发回写覆盖阶段全景）。
- **taskBudgetFor 分段计价（评审 P1，2026-11-24 修）**：加 `withTransfer` 参数 — 分发段=true 用包 `totalSize`（与行级 rowDeadlineOf 一致），重启段=false 用 null；之前两段都传 null 使分发段任务级预算不含传输，大包多行在 6h floor 下提前 TIMEOUT。
- **制品侧并发/清理（评审 P2，2026-11-24 修）**：建包 insert + finalize updateById 捕 `DuplicateKeyException` → 30_161（check-then-act 撞 uk 不再 500）；`promoteShadow` 幂等（已 DRAFT 不再二次清空 manifest 成孤儿）；finalize 校验落盘文件真实存在；`excessRanks` 只算 FINALIZED（DRAFT 不占保留名额）；`generateVersion` 修 off-by-one（最后一个候选 base-N 现会被检查）。错误码注释 30_171/30_172 → 30_174/30_175（源码；V36 迁移注释未动以免 checksum mismatch）。
- **幂等用例不再空转（评审，2026-11-24 修）**：`DistributionRowExecutorTest` 预置 tmp 用本次 item id + 正确绝对路径；顺带修实现 bug — `transferAll` 按 `transferOne` 返回的实际字节累加，短路（tmp 指纹一致）时 `bytes_transferred` 不再虚高。
- **测试红线同 file-dist**：行执行器测试 mock `LoggingSshConnection`（经 `ReleaseSshConnector` seam）+ 内存假远端 FS（目录清单+文件内容+真实 sha256，cp/mv/rm 真实改状态 → I6 断言是状态断言）；禁连真机。

---

## 生命周期与回滚（BA4，`release/service/ReleaseTaskService` + Controller task 端点）

> SPEC §5.4 创建冻结 / §7 回滚 / §8 全端点。提交/继续/重试/取消直调 `ReleaseExecuteService`（BA3），本节只记 BA4 新增契约。

| 文件 | 作用 |
|---|---|
| `release/service/ReleaseTaskService.java` | 生命周期编排：**创建即冻结**（范围解析 → I3 创建时点互斥 → 逐实例终解析与试算回显比对 → from_version 仅账本 → 同事务 task(DRAFT)+batches+items）/ 详情三读 / 删除（DRAFT+终态，行/批/单手工级联）/ **回滚单生成**（单批 AUTO + failPolicy=CONTINUE 已拍板）/ current-versions 台账反查 |
| `release/dto/ReleaseTaskCreateRequest.java` | 创建入参：`confirms[]` 逐实例试算回显（`multiHitConfirmed=true` = D7 确认子集冻结进 confirmedFiles；false = 单命中回显仅作漂移比对）；批次自动划分（服务集×集群，无 gateOverrides/failPolicy — 2026-11-25 简化删除） |
| `release/dto/ReleaseTaskVO.java` 等 | task/batch/item/detail VO（record；行大列 placementJson/resolvedJson/backupManifest/commandLog 只在 `ReleaseItemDetailVO`，列表 VO 不带） |

### 契约与坑（BA4 补）

- **落位单值化三处契约（2026-11-25，DESIGN_RELEASE_PLACEMENT_UX 实施）**：① **create 前置一致性扫描** — `PlacementOverrides.validateConsistency(confirms, placementDefault.targetDir())` 在 `resolveAll` 之前跑，冲突 → **10_001 点名实例+原因**（旧行为把同机多目录吞成 30_167，根因是 resolveRow 的 catch 把 10_001 也吞了）；② **resolveRow 改用 `PlacementOverrides.merge`**（与 probe/create 共用同规则）+ `new PlacementSpec(base.targetDir(), frozen)`；③ **回滚 ARTIFACT 行包级回退** — 文件级 targetDir 优先、null 回退源行包级 `srcSpec.targetDir()`，落 `new PlacementSpec(targetDir, List.of(new FilePlacement(fromFile, null, patterns, List.of())))`（RESTORE/NONE 行 targetDir=null）。IT：TaskApiIT「同行两个不同 targetDir → resolveAll 之前抛 10_001 不是 30_167」+ RollbackApiIT 包级回退用例。
- **30_167 比对是「名字集合」比对**：终解析 hitFiles 与回显/确认清单按 name 集合相等（顺序无关、mtime 无关）；验账 DRIFT 只告警不算 stale。全部行逐一探测后一次性点名（cap 5 台 + 等共 N 台）。
- **from_version v1 仅账本**（SPEC §5.5 优先级 2/3 影子补账不实施 — 版本规则无存储位、手工登记无 API 契约，SPEC 内部缺口按现实收紧）：`selectLatestSuccessByProcessId` 的 to_artifact/to_version；无账本 → from_* = NULL「未登记」。影子来源枚举/转正逻辑（I8）已就位，后续可启用。
- **回滚行构造**：ARTIFACT 档 = 复用源行 placement（fileName 换 from 制品名 / patterns 保持 / confirmedFiles 清空，文件级 targetDir 优先、null 回退源行包级 targetDir — 2026-11-25 单值化）+ to=源.from、from=源.to；RESTORE_MANIFEST 档 = action=RESTORE_MANIFEST + **源行 backup_manifest_json/backup_root 原样抄入**（`batchInsert` 已含这两列 — 正向行恒 NULL）；NONE 档 = SKIPPED 行 + error_message 记点名原因。
- **回滚仅限终态源单（2026-11-25 简化）**：非终态直接拒绝（在途单先取消）；不再有「先取消源单再回滚」的闸门期语义。回滚单创建后自动 distribute→restart 接续（应急动作速度优先）。
- **按失败行一键重建（2026-11-25，`POST /tasks/{id}/recreate-failed` → `ReleaseTaskService.recreateFromFailed`）**：终态处置「重建单」的自动化。守卫链 = ROLLBACK 源拒 / 非终态拒 / 无 FAILED 行拒（全 30_164）→ 逐失败行 `placement_json → InstanceConfirm` 搬运（FilePlacement↔FileConfirm 字段一一对应；`multiHitConfirmed` = 冻结清单含非空 confirmedFiles，与创建期「true 才冻结 confirmedFiles」互为逆运算）→ scope=失败行 CUSTOM 子集 → **委托 create() 走完整创建链**（30_167 点名/30_163 互斥/I10 门全生效，实例漂移创建时即拦）。默认名「源单名 · 失败重建」或「服务集名 · 版本号」。前端详情页按钮（DEPLOY+终态+failedCount>0）→ 跳新单详情。IT：TaskApiIT 用例 8（重建后新单全链路 SUCCESS）+ 守卫用例。
- **rolled_back_by 回填 hook**：`ReleaseExecuteService.backfillRolledBackByIfNeeded`（summarize 落终态后调用）— 仅回滚单 SUCCESS 回填源单（PARTIAL/FAILED/CANCELLED 不算被回滚）；SQL 带 `rolled_back_by IS NULL` 守卫（I5 只写一次）。
- **V37 迁移**：`release_item.to_artifact_id/to_version` 放宽可空 — RESTORE_MANIFEST 回退至「未登记」时无值可填（行执行器 `loadArtifact` 早已按 NULL 分支处理）；正向行由创建门保证非空。current-versions 跳过 to_version 空的行（前端显示「未登记」）。
- **V36 原文修订（2026-11-25）**：`release_task.artifact_id` 建表即**可空** — `pickRollbackArtifactId` 对「全部行 from 未登记」（首发场景）返回 null，原 NOT NULL 与代码契约冲突曾致回滚建单必炸（DataIntegrityViolation: Field 'artifact_id' doesn't have a default value）。因发版功能未上过生产、迁移仅存在于本地 dev/测试库，按惯例（SPEC §12）直接重写 V36 原文、本地库 drop release 表 + flyway history 后重建，不走新版本号。
- **V38 迁移（2026-11-25）**：DROP `release_task.fail_policy` + `release_batch.gate` — 重启段状态机简化，删 PAUSED/WAIT_GATE 停等态与 proceed/retry-failed 端点（用户无暂停发版需求；MANUAL 闸门与 v2 批全量并行派发语义冲突、收口 hasPendingBatch 恒 false 实为死代码）。失败处置 = 整单回滚或重建单。**坑**：改迁移文件后必须清 target/classes 下的编译残留（旧 V38 曾经 target 泄漏进两库 history，手工 DELETE 后重跑）——spring-boot:run 与 IT 都从 target/classes 解析迁移，src 删文件不等于 target 删文件。
- **停止策略单级覆盖（2026-11-25，重写 V36 加两列，不新增 V39）**：`release_task.stop_mode` / `stop_observe_seconds` 可空 — NULL=跟随系统默认（优雅 / `stop-revive-watch-seconds`），显式值随单冻结。创建门校验观察窗 0-120；`ReleaseStopPolicy` 纯函数回退，行执行器 STOP（force=FORCE）与 `ReleaseTimeBudget` 覆盖版重载共用；回滚单/重建单继承源单值。前端向导第 4 步场景预设（标准/极速/停止慢/启动慢）+ 高级逐项档位，「跟随默认」档提交时不传字段（=NULL）。**迁移策略**：发版未上生产，直接改 V36 原文（本地库 drop 四表 + flyway 36/37/38 重建），绝不新增版本号。
- **BACKUP manifest 合并保留（2026-11-25，补分发的伴随修复）**：`RestartRowExecutor.backup()` 重跑时 RESOLVE 命中的"旧文件"可能已是上次落位的新文件（同名覆盖/版本改名，命中按 pattern 实况）——整列重建 manifest 会把真旧版备份挤出清单（备份文件还在盘上但 RESTORE 拿不到）。修复 = 循环后合并前次 manifest 中 bakPath 仍在盘且未被本轮覆盖的条目（去重 + pathExistsQuietly）。
- **RESTORE_MANIFEST 不删新落位文件**（§7「尽力恢复」字面语义，行执行器按 manifest 原名回放）：残留新文件靠下次发版 coExistWarn 点名，测试断言勿写「新文件被删」。
- **I4「最新 SUCCESS 行」排序**：`finished_at DESC, id DESC`（finished_at 是秒级 DATETIME，回滚紧随正向会同秒并列，id 雪花单调作确定性 tiebreaker）；行执行器收尾写 `started_at/finished_at`（BA3 漏写、BA4 补）。
- **MP 条件布尔不短路取值**：`wrapper.like(cond, col, keyword.trim())` 在 keyword=null 时照样 NPE — 先归一变量再进 wrapper（`ArtifactService.page` 同款先例）。
- **测试**：`it/release/`（TaskApiIT 全链路/多命中/互斥双时点/滚动/崩溃恢复/RBAC · RollbackApiIT 回滚全链路含 rolled_back_by 回填 · PreviewResolveIT 试算分组 · ArtifactApiIT 包生命周期 · EngineSmokeIT 冒烟）共用 `it/release/ReleaseMockRemote`（内存假远端 FS + 逐身份 mock LoggingSshConnection；ssh 路由按生命周期建模：kill -0 按启停状态、kill -TERM 杀假进程、setsid=exec_start 已下发、/proc NOW/ETIMES 恒定值保身份比对一致）。test profile 无 Worker — IT 走 HTTP distribute/restart 手动驱动两段（**remoteDirs 必须并发安全**：逐行并行执行同时路由 exec/write，HashMap 会 ConcurrentModificationException）。IT 创建发布单必须带 `files[].patterns`（v2 缺省=文件名精确匹配，不下发 pattern 则旧文件不命中→零命中新增→备份链断）。

---

---

## 预演目录清单与总进度计数（V2 缺口补齐，2026-11-24）

| 文件 | 作用 |
|---|---|
| `release/dto/ReleaseListDirsRequest.java` / `ReleaseListDirsVO.java` | `POST /release/preview/list-dirs` 入/出参：{serviceId, scope, targetDirs[]} → 逐实例逐目录 {targetDir(请求原样), absPath(拼 deploy_path), exists, readable, entries:[{name,size,mtimeMillis}]} + probedAt。嵌套 record 显式 @Schema 命名（ReleaseDirProbeItem/Dir/Entry），避免裸名撞其它域 |
| `release/service/ReleasePreviewService.java#listDirs` | **复用 preview/resolve 同一 seam**：scopeResolver → 行级并发投 sshExecutor → 同身份锁内串行 → `TransportPlacementProbe.statDir`（只读，**不跑 find / pattern 匹配**）→ 统一关连接。单目录异常降级为 exists=false/readable=false，不拖其它实例/目录。目录合法性走 `PlacementSpecValidator` 同一道门 |
| `release/placement/PlacementResolver.java#joinDir` | 提升为 public static：list-dirs 的 absPath 与落位解析共用同一路径基准（`.` = deploy_path 根、绝对条目原样） |
| `release/mapper/ReleaseItemMapper.java#selectPhaseCounts` | 总进度带分段计数：一次 SQL 条件聚合 `JSON_EXTRACT(stage_states_json,'$.TRANSFER.status')` / `'$.VERIFY.status'`，兼容 DISTRIBUTED 静止态（stage 列被 markDistributed 清空，**不能靠 stage 判**）. 用 Map 接两列避免 record 构造器映射坑 |
| `release/dto/ReleaseTaskVO.java` / `ReleaseTaskService#toTaskVO` | 增 `distributionDoneCount` / `restartDoneCount`（totalCount 作分母）。聚合查询失败 catch 降级 0，前端有 items 派生兜底，不拖垮 task 端点 |

- **前端契约**：`previewReleaseListDirs` 一次探测后本地缓存，pattern 输入停顿 350ms 只做 fnmatch 不发请求；`absPath` 用于与落位解析回显对齐。
- **测试**：`ReleasePreviewResolveIT` 2 例（逐实例逐目录可读/不存在/`.` 绝对根 + 非法目录 10_001 / CUSTOM 越界 30_166，transport 全 mock 禁连真机）；`ReleaseTaskApiIT` 全链三时点断言分段计数 0→1/0→1/1。release 域 47/47、全量 1694/1694 通过。

## 落位 UX 单值化与统一探测（2026-11-25，DESIGN_RELEASE_PLACEMENT_UX 实施）

- **设计真相源**：`docs/DESIGN_RELEASE_PLACEMENT_UX.md`（D1–D11 + 4 条评审修订：coalesce 一致性比对 / confirms 语法校验收口 / patterns 并集显式映射 / 实施前确认旧数据形状）。
- **后端落地**：PlacementSpec 单值 `(targetDir, files)` · Validator 双入口（required/optional）· Resolver 去候选去 find 兜底、目录不存在=unresolved 阻断（不 mkdir）、confirmedFiles 名字集合全等 · `PlacementOverrides` 收口（validateConsistency coalesce 全等 + merge 三处共用）· `PlacementCache`/`statFile` seam + `probeRow`/`newCache` · `POST /preview/probe` 三合一（FULL/FIND_ONLY、行级冲突标红不 400、find 2000 行上限/50 条截断）· RestartRowExecutor 删 mkdir · ArtifactVersionNames 删 derivePattern · create 在 resolveAll 之前一致性扫描抛 10_001。
- **数据形状**：`JsonUtils` 关了 FAIL_ON_UNKNOWN_PROPERTIES — PlacementSpec 改形状后旧 `placement_json` 的 `targetDirs` 会被**静默丢弃**；实施前已确认 dev 库 release 四表干净无旧形状数据。
- **测试**：`PlacementResolverTest` 19 / `PlacementSpecValidatorTest` 10 / `PlacementOverridesTest` 13（新）/ `RestartRowExecutorTest` +2（REPLACE 无 mkdir、目录消失如实 RowFail）/ `ReleaseProbeIT` 6（新：三合一一次返回+cache 零 statFile / patterns 缺省按精确名侦察 / 一致性冲突标红不整体 400 / FIND_ONLY 只回 find / 50 条截断 / 未填目录 10_001）；ResolveIT / TaskApiIT（含「同行不同 targetDir → 10_001 不是 30_167」）/ RollbackApiIT（包级回退）/ SmokeIT 全绿。

## 发布 UX 三批改造（2026-11-26：侦察净化 / 两段日志 / 权威当前安装目录）

- **侦察排除平台内部路径（截断前）**：`PlacementResolver.probeRow` ③ 在 FIND_OUTPUT_LINE_CAP 计数**之前**过滤 `.stoneplus-rel-bak/`（备份根）、`.stoneplus-rel-bak.<itemId>.<ts>`（整目录备份标记目录）、`*.stoneplus-rel-tmp.<itemId>`（传输临时）— 命名族常量收口 `ReleasePaths`，判定按路径段（段本身命中即内部，不看文件名）。否则连续发版时上次备份先吃掉 2000 行输出与 50 条命中额度。单测 `probeRow_platformInternalPaths_excludedBeforeCap`（60×3 条内部命中 + 50 真实命中 → 不截断）。
- **两段 command_log 续写**：`RestartRowExecutor.run` 改为 `ReleaseCommandLog.continuingFrom(item.getCommandLog())` 起步，finally 写回合并 JSON — 详情抽屉可同看分发段（RESOLVE/TRANSFER）与重启段（STOP→VERIFY）全量命令。`ReleaseCommandLogTest` 锁 round-trip/损坏降级/USER 不二次脱敏。
- **权威当前安装目录（I4 账本）**：`ReleaseProbeVO.Item` 增 `ledgerDir`（相对部署路径，`.` = 部署根；null = 无 SUCCESS 账本/逐文件 targetDir 多值无法唯一判定）+ `ledgerDirExists`（探测时经共享 `PlacementCache.statDir` 校验存在，与落位目录同目录时零额外远端调用；null = 未校验/行级降级）。数据源 = `selectLatestSuccessByProcessId` 行 `resolved_json`（DistributionRowExecutor.ResolvedPlan，targetDir 为绝对路径）→ `PlacementResolver.relDir` 换算（已提升 public）。语义：平台自己上次成功发布的位置，比 find 候选可靠；UI 表达「平台记录当前位置」，**不写「当前应用位置」**（find 候选 ≠ 实际运行位置）。

## 并发扩容（2026-11-26：threadPoolSize / hostConcurrency）

- **`release.threadPoolSize` 5 → 10、`queueCapacity` 5 → 10**（Java 默认 + application.yml 显式块）：全局行级并发 = `releaseExecutor` 线程数 = 全局 `Semaphore` 许可数（构造器 `new Semaphore(threadPoolSize)`，两者恒等）。真实 SSH 并发 = min(全局 10, 主机数×hostConcurrency)。**队列不是节流器**：准入在协调者 `acquirePermits` 阻塞（拿不到许可的投不进池），队列恒空；AbortPolicy 保持"走到拒绝=编码错误"的探测器语义。扩的理由：单发布单 60 目标场景，行执行器只在阶段边界短事务写库（不整行持 DB 连接），prod Druid max-active=100 有余量。
- **同机并发由硬编码 `Semaphore(1)` 提为 `stone-plus.release.host-concurrency`（默认 2）**：`ReleaseRunContext` 构造器新增第三参 `hostConcurrency`（内部 `Math.max(1, ...)` 防误配 0），`hostPermit()` 的 `new Semaphore(1)` → `new Semaphore(hostConcurrency)`；两处 `coordinate*` 从 properties 注入。**⚠️ 放宽的边界**：同机多服务若端口/共享配置/启动顺序有依赖，并行会搅乱 STOP 的 3s 复活检测与 start 预匹配红线（`STOP_VERIFY_FAILED` / `START_PRE_MATCH_READY`）；建议 ≤2，确认独立后再调大。改 `hostPermits` 语义需同步本条与 `ReleaseRunContext` 类注释。
- **测试连带改**：`DistributionRowExecutorTest` 4 处 `new ReleaseRunContext(..., 2)`（行执行器直驱不走准入，值不影响行为）；`ReleaseTimeBudgetTest.taskBudget_行数超线程数时` 显式 `cfg.setThreadPoolSize(5)` 锁住 lanes=5 公式形状，避免默认值变更导致假红。
- **行提交许可归还（2026-11-26 二次修正后定稿）**：三处提交点（分发/补分发/重启）收口 `ReleaseExecuteService.submitRow`（包级可见供单测直驱）— **契约: 调用方已 acquire 成功**。两条归还路径互斥且缺一不可：① 提交成功 → **runnable 的 `try/finally`**（不能绑 `whenComplete`！见下）；② 提交被拒（RejectedExecutionException）→ runnable 从未执行、finally 不跑，catch 中当场归还（否则永久泄漏）。
  - **为什么必须绑 finally 而非 future 完成回调**：`f.cancel(true)` 让 whenComplete 立即触发，但 JDK 的 cancel(true) **不中断已跑的 runnable**（`mayInterruptIfRunning` 对 CompletableFuture 无效），行仍在 SSH 操作远端；若归还绑 whenComplete → 许可提前归还 → 协调者准入新行到同一主机槽位 → 僵尸任务与新任务并发操作同机（正是 STOP 复活检测/start 预匹配互相污染的时序条件）。扩容到 hostConcurrency=2 后此窗口从"无第二槽位可补"变成真实风险。
  - **日志降噪**：提交被拒日志不再承诺"已归还许可"（状态承诺易随改动失真，误导线上排查）；whenComplete 中 `CancellationException` 属预期取消路径，不打 error。
  - **测试守卫**：`ReleaseExecuteServiceTest` 三例 — 提交被拒/正常完成走真实 `acquirePermits` + `globalAvailablePermits()` 数字断言（布尔断言盖不住 Semaphore 超发）；第三例用 latch 卡住 runnable，断言 cancel 后任务退出前许可不归还。两处修复均做反向验证（退回旧写法测试必红）。

## 相关文件

- 设计定稿：`docs/SPEC_RELEASE_ROLLBACK_V2.md`（§7 端点、§9 UI/UX、§14 决策）
- 历史设计：`docs/SPEC_RELEASE_ROLLBACK.md`（§5 试算/落位解析、§7 回滚判定、§9 权限/错误码/配置）
- 数据源与线程模型参照：[`topology.md`](./topology.md) · [`distribution.md`](./distribution.md)
