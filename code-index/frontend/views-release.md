# 前端页面 — 服务发版（发版管理 V2）

> **代码位置**：`stonePlusWeb/src/views/release/`
> **职责**：发布单列表（双 Tab）/ 发布向导四步 / 发布单详情与回滚确认流。
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。后端契约见 [`../backend/release.md`](../backend/release.md)；设计看 `docs/SPEC_RELEASE_ROLLBACK_V2.md`（v1 未覆盖部分看 `SPEC_RELEASE_ROLLBACK.md`）。本文件只记「源码里读不到的东西」。

---

## 页面

| 文件 | 作用 |
|---|---|
| `ReleaseListView.vue` | 双 Tab（发布单 / 制品库）。制品库 Tab 拥有版本包三步上传流（建包 → 追加文件 → 定稿抽屉）+ fileCount/totalSize/status 列；状态筛选在前端做（page 接口无 status 参数）。发布单 Tab 在途态 10s 低频轮询、全终态自停（列表轮询本页内联）。**发布单表 2026-11-26 加独立「类型」列（发布/回滚 tag）+「关联」列**（回滚单 → `源自发布单 #尾8位` 可点击跳源单；发布单 → `已被回滚单 #尾8位 回滚` 淡紫链接，悬停 title 显示全量 id；名称列不再挂徽标）；副标题改用户语义「管理版本包、发布单与回滚记录」 |
| `ReleaseWizardView.vue` | 四步：① 只选 FINALIZED 包（上传入口链到制品库 Tab）→ ② 范围三档 → ③ 落位与探测（**2026-11-25 四块重排**，DESIGN §2.1；**2026-11-26 候选位置抽屉化**）→ ④ 发布单元只读预览+滚动间隔+启停策略（场景预设 4 档 + 高级逐项档位覆盖）+ 冻结表（含「备份位置」列）。深链 `?serviceId&clusterId` 预选；每步门控。块 3 主表只剩：实例 / **本次落位目录**（永远跟随当前输入 `currentDirAbs`，不拿上次探测 dirAbs 冒充；`dirVerified` = 未 dirty 且探测 absPath == 当前输入 — 只有此时 dirExists 才有效，否则「已改动, 待重新探测」黄 tag 或「目录不存在」红 tag 或「与平台记录一致」绿 tag）/ **候选位置 ×N**（开抽屉）/ **操作 = 重新侦察**（行级 `reconPids` loading，不再全局禁用整表）。原「这台单独改」输入列与行内侦察清单已收进**候选位置抽屉**（600px）：平台记录当前位置（`ledgerDir`+存在性 tag，无账本显「首次发布或非本平台发布」）→ 实例目录覆盖输入（hint 明说对整台所有包内文件生效）→ 候选位置表（目录/命中数/最近修改，「当前选定」「平台记录位置」徽标，行展开看命中文件明细，`选为落位目录` 后自动 FIND_ONLY 刷新本机候选 + 全局 dirty 门控要求重新探测） |
| `ReleaseDetailView.vue` | 操作条按 V2 状态机（DRAFT 分发 / DISTRIBUTED 重启；无 submit）+ 总进度带（分发 x/y → 重启 x/y → 验证完成）+ 行级七阶段胶囊链（stageStatesJson，2s 轮询）。**行展开已删（2026-11-26）→ 行末「详情」开右侧 720px 抽屉**：实例身份头（状态/批次/版本链/耗时）+ 七阶段 el-timeline（buildStageChain 全序、空心=待执行、失败阶段带 errorMessage）+ 解析结论表 + 备份清单表 + 命令日志（stdout/stderr **分区同显**，不再二选一）；**解析结论消费的是执行账本形状**（`resolvedJson` = `DistributionRowExecutor.ResolvedPlan`: `files[{artifactFile,targetDir,willBackupNames,isNewFile}]`，手工 interface 解析 — **不是** preview 的 `ResolvedFile` 展示形状，账本无 `hitFiles`/`coExistWarn`；曾按展示形状渲染致 `hitFiles.map` TypeError 整抽屉渲染中断、备份清单陪葬成空骨架，2026-11-27 实证修复）；抽屉缓存口径 = `shouldRefetchRowDetail`（缓存记「取数时行状态」：无缓存/RUNNING/状态推进一律重取，同终态用缓存 — 只认 id 会把 DISTRIBUTED 时的空备份清单冻结到终态页）；抽屉开着且行在途 2s 定时重取（命令日志/备份清单实时增长）；`drawerRow` 存行 id、行对象从轮询 items 实时派生（抽屉头部状态/阶段随执行推进）；手动刷新清抽屉缓存；页头副标题 = `服务集 · 发布至/回退至 版本`，descriptions 不再重复服务集 |
| `ReleaseRollbackDrawer.vue` | 回滚确认抽屉（props: modelValue/sourceId/sourceStatus/summary；成功 emit `rolled-back`）——v1 契约不变 |

## 契约与坑

- **版本包三步流**：`POST /release/artifacts` 是 **query 参数**建包（不是 multipart；version 可空）；`POST /artifacts/{id}/files` 才是 multipart 单文件追加。前端多文件**串行**追加（失败即停，已成功文件留包内）；FINALIZED 包不可增删文件。向导第①步只列 `status=FINALIZED && fileCount ≥ 1 && source=UPLOADED`，不调用上传端点。
- **落位计划 v2 形状（2026-11-25 单值化）** = `{targetDir 单值, files:[{artifactFile, patterns?}]}`（顶层无 fileName/action；文件级 targetDir 字段已从 UI 删除 — 目录只按「整台」在实例表格设置，逐实例覆盖经 `confirms[].files[].targetDir` 整台同值下发，后端 coalesce 一致性校验）。**pattern 缺省不下发 = 后端按新包名精确匹配**（derivePattern 推导已删）；灰显建议 `suggestPattern(fileName)`（`app-1123.2.0.jar → app-*.jar` / 点号版本 → `app.*.jar` / 无版本 → null）一键 `[采用]` 不自动生效。
- **统一探测（2026-11-25 D11）**：第③步「探测一次」= 一次 `previewReleaseProbe({..., placementDraft, confirms, mode:'FULL'})` 三合一（目录清单 + 落位解析 + 侦察建议）；`[重新侦察]` = 同请求 `mode:'FIND_ONLY'` + `scope={type:'CUSTOM', processIds:[pid]}`，只更新该实例 findHits。**探测后只清失效勾选**（`revalidateConfirms` 纯函数：旧勾选是新命中集合子集 → 保留，否则清键并提示「N 处要替换的文件已变化，请重新勾选」，不再整体清空）。list-dirs / resolve 端点保留但向导不再调用。
- **第③步四块（DESIGN §2.1）**：块 1 单值目录输入+探测按钮+时间戳（候选列表增删排序已删；「发版不创建目录」提示）；块 2 逐文件识别特征表（无文件级目录列）；块 3 实例明细表（落位目录读 probe 回显 `dir.absPath`+目录不存在红 tag；「这台单独改」行内输入 `dirOverrides`；侦察位置按 `relDir` 聚合 + `[采用]`；展开逐文件 = 将备份老文件/备份到（`.stoneplus-rel-bak/<发布行ID>/` 规则化占位）/新文件放到/目录来源（`TARGET_DIR_SOURCE_LABEL.EXPLICIT` / 「这台机器单独设置」）/同族未匹配/多命中勾选抽屉）；块 4 确认清单三段（将备份点名 / 纯新增黄警告**不阻塞** / 「需要你处理」任一非空阻断）。`findTruncated` 文案「部分实例侦察结果较多，仅显示前 50 条」。
- **批次 = 发布单元**：按集群自动分批（未分组收留末批），不再手划 processIds；闸门唯一数据源 `manualClusterIds`，不要直接改 computed 出的 unitBatches（重算会丢）。滚动间隔档位 0/15/30/60/120/300 固定单选（`RELEASE_ROLLING_INTERVAL_CHOICES`）。
- **滚动间隔语义 = 只管单元内（2026-11-29 文案收口）**：**单元间永远并行**，本参数只管**单元内** —— 0 = 单元内并行；>0 = 单元内逐实例串行、**上一实例走到终态后**再等 N 秒（不是「启动后固定隔 N 秒」）。⚠️ 发版的**文件分发段永远全行并行**，该参数只作用于重启段（STOP→备份→替换→START→验证）；「并行」档也不是无限并发（全局 `thread-pool-size` + 每主机 `host-concurrency` 双信号量）。**文案走 `describeRollingInterval(seconds, '发布单元')`（`utils/releaseWizard.ts`）**——历史上向导/详情确认框各写一句且漂移成「批内/每台之间」等不同说法（重启域更曾写成「单元间等待」，与实现相反）；发版侧 2 处 + 重启侧 2 处已统一走 helper 并有回归测试。**勿再手写这句。** ⚠️ **量词用「实例」不用「台/机器」**：一行 = 一个实例，一台机器可跑同一服务集的多个实例（同机多实例 = 多行，间隔逐实例各算一次）——说「每台」会让人低估整单耗时。本域遗留的「N 台实例」量词已在确认框统一为「N 个实例」（拓扑域本来就用「个实例」）。
- **启停策略（2026-11-25）**：向导第 4 步场景预设 `RELEASE_STOP_PRESETS`（标准/极速/停止慢/启动慢）+「高级设置」逐项档位（停止类型/观察窗/验证次数）覆盖；watch 预设同步三个 choice，`'DEFAULT'` 字符串哨兵 = 提交时不传字段（= 后端 NULL 跟随默认），不用 null 作 radio value（Element Plus 渲染不稳）。常量在 `constants/enums.ts`（`RELEASE_STOP_MODE_CHOICES` / `RELEASE_OBSERVE_CHOICES` / `RELEASE_VERIFY_CHOICES`），`strategyPayload()` 负责哨兵→字段转换。`schema.d.ts` 已手动同步新字段（已入库，下次 gen:api 从新 DTO 自动覆盖）。
- **多命中确认粒度 = (processId, artifactFile)**，不是 v1 的整实例；用 `fileConfirmKey` 拼键。create 的 `confirms[]` 按实例聚合、每文件一项（`multiHitConfirmed` 恒 true；`targetDir` = 整台覆盖值或 undefined）。
- **第③步门控（§2.3，`step3BlockCounts`/`step3BlockReasons` 纯函数）**：未探测「请先探测目标机器」/ 已脏「落位信息已改动，请重新探测」/ 目录不存在「N 台机器的落位目录不存在，请修正位置后重新探测」/ 未解析「N 项无法确认落位，请重新探测」/ 多命中未确认「N 处匹配到多个文件，请勾选本次要替换的」。**纯新增（零命中）不进门控**（黄警告，设计明确「异常信号不是错误」）。planSig 覆盖 targetDir/dirOverrides/confirms/fileDrafts，任一变动即 dirty 需重探。
- **阶段全景**：`stageStatesJson` 形状 `{STAGE:{status,startedAt,finishedAt}}`；胶囊链缺席 = 待执行。总进度带优先消费 task VO 的 `distributionDoneCount` / `restartDoneCount`（后端按 JSON_EXTRACT 聚合，分母 = totalCount），字段缺席才退回 items 的 stageStatesJson 前端派生（兼容旧后端）。
- **状态枚举**：task 10 态（v1 PENDING/RUNNING 已删）；item 增 DISTRIBUTED；phase = DISTRIBUTION/RESTART。历史在途四态判定已改为五态（DISTRIBUTING/DISTRIBUTED/RESTARTING/WAIT_GATE/PAUSED）。
- **术语红线（v1 SPEC §10.6）**：用户可见词 = 发布单（回滚单）/ 发布单元 / 闸门 / 落位 / 探测 / 当前版本 / 目标版本；禁用 = 任务、job、灰度组、卡点、扫描、爬取、源版本、旧版本（回滚语境「回退至」除外）；「尽力恢复 ≠ 精确回滚」不得混称。
- **确认框红线**：生成发布单 / 开始重启 / 回滚确认框必带「先停止现有进程再启动新版本，期间服务不可用约几十秒（停止+启动窗口）」；「分发文件」确认框强调**服务不中断**。
- **30_167 处理**：回向导第 3 步、强制重新探测（错误 message 只有实例名列表，无结构化行 id）。
- **纯逻辑单一真相源**：`utils/releaseWizard.ts`（路径拼接/建议/计划构建/发布单元/门控三项/勾选失效比对/阶段全景；fnmatch+matchNames 保留但向导不再本地预演命中）/ `utils/releaseDetail.ts`（详情 + 回滚文案）/ `composables/useReleasePolling.ts`（2s tick 终态自停）。api 层端点见 `api/release.ts`（`pnpm gen:api` 从 schema 派生；schema.d.ts 必须入库）。

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端契约：[`../backend/release.md`](../backend/release.md)
- 邻域：[`views-topo.md`](views-topo.md)（发版按钮/在途 alert 落点） · [`views-file.md`](views-file.md)（SFTP 浏览候选通道）
