# 文件分发 — `distribution/`

> **代码位置**：`io.github.alablan.stoneplus.distribution`
> **职责**：Excel 模板导入 → 远端预检 → 批量分发；**与通用 task 系统完全解耦**（不碰 ssh/core / task/ / BackpressureDecider / TaskItemWriter SPI）。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `distribution/` — 文件分发业务包 (SPEC_FILE_DISTRIBUTION, 2026-10-16 后端实施)

> 主机间批量文件分发 (Ansible 简化版): Excel 填单 → 解析静态校验 → 预检 → 预览确认 → 异步执行 → 行级结果。
> **与通用 task 系统完全解耦** (四个不碰: ssh/core / task/ / BackpressureDecider / TaskItemWriter SPI) —
> 自有两张表 (`file_dist_task` V22 草稿即记录 + `file_dist_item` 行状态机), 前端全走 `/file-dist/*` 不碰 `/tasks/*`。
> 线程模型: `distExecutor` (固定 20+队列 20, ThreadPoolConfig 第 5 池) + **双信号量准入** (先源主机 ≤8 后全局 20) —
> 节流在信号量, 队列只是时序缓冲; **禁虚拟线程** (MINA 2.13.2 全阻塞等待 = synchronized+wait, JDK21 钉死载体, SPEC §0.11 源码实证)。
> **统一路径语义 (2026-10-16)**: 两种模式 (文件/目录) 的目标路径都 = **目标父目录**, 目标名称通用选填 (留空 = 与源同名) — 目录模式即"解包后改名落位"。

| 文件 | 作用 |
|---|---|
| `distribution/controller/FileDistController.java` | `/file-dist/*` **十端点**: template 模板下载 / import(不带 draftId=新建 DRAFT, 带=覆盖) / tasks 列表 / {taskId} 详情 / {taskId}/preflight / {taskId}/rows / {taskId}/submit(confirmSkip) / {taskId}/rows/{itemId} 详情 / cancel / DELETE; 类级 @RequiresRole 拒 GUEST; **cancel 端点已 @Deprecated + 前端不暴露入口** (协作式软停: 排队行真取消, 在途行靠传输循环逐块自查点退出, 完全停顿的 socket 不响应 interrupt 只能等 TCP 放弃 — "点了取消却还在跑"误导用户, 端点仅留作运维兜底直调) |
| `distribution/service/FileDistImportService.java` | EasyExcel Map 解析 (headRowNumber=1 后 invoke 已是数据行, **不做 num==1 盲跳**, 示例行靠 "(示例)" 后缀识别; 实测全空字符串行不进 invoke) + 14 列静态校验 (行级 INVALID 点名列名) + **cleanPath 路径归一 (2026-10-21: srcPath/dstPath/dstName 剥尾斜杠 — 尾斜杠让 nameOf 得空串, 远端 tar 显式失败/本机静默传空目录; 根 "/" 保留给 checkPath 点名拒绝)** + 主机/账号现查现挂 + 覆盖重传 (行集替换/预检清空, 仅 DRAFT); 全部行 INVALID 保持 DRAFT (可执行行数=0 阻断提交, 无 FAILED_DRAFT 特殊态); 命令列只剥首尾空白保留内部换行 (多行脚本 heredoc 语义) |
| `distribution/service/FileDistPreflightService.java` | 预检 (DRAFT 页按钮, 同步秒级): 按 (主机,账号) 去重每身份一条连接探测源/目标远端事实 (存在/类型/大小/读权限/du/df/探测性写入判可写/同名标注 dst_exists); 本机源行零 SSH 本地 stat; **无豁免分支** (源前置命令已删除, §0.2); 失败行 INVALID+fail_stage=PRECHECK; 可重复点 (PRECHECK 行重置后重检, PARSE 行不参与); **任务总字节护栏**: 预检收尾 Σ 可执行行源大小 > maxTaskTotalBytes(默认1TB) 全部翻 INVALID (尺寸未知的行计不进, 尽力拦截); **线程模型: 整体同步 / 行级并发 / 连接内串行** — 行任务投 `sshExecutor` (秒级短任务是该池设计画像; 管线积压最坏排队 ~15s 仍在 HTTP 30s 预算内), 每身份一把锁保证单条 SFTP 连接上探测串行 (SftpClient 非线程安全), 源段与目标段先后各持各的锁绝不嵌套 → A→B 与 B→A 交叉分发无死锁; **手写构造器把 @Qualifier 放参数上** (不用 @RequiredArgsConstructor — 字段级 @Qualifier 不复制); du 用独立 2min 超时 (大目录元数据扫描远超 probeTimeout, 静默失败会让尺寸/磁盘护栏失效) |
| `distribution/service/FileDistExecuteService.java` | 执行 harness: submit 门槛 (预检必须过 + **实时行表计数**而非任务表快照 — 预检会翻行状态, 快照会过期) / run: CAS claimRunning → 双信号量准入喂行 (先源主机后全局, 逆序释放) → 等全部行终态 (1s 心跳 + 任务级 4h 超时) → 汇总 markFinished; cancel 经 activeRuns 通知 ctx.cancelled + interrupt 在途 future + cancelPendingRows (排队行真取消); 崩溃恢复在 FileDistStartupCleaner; 打包产物终态尽力清理; 终态口径 = **参与执行的行** (deriveFinalStatus: 取消优先 → 全跳过算 SUCCESS → failed==0 算 SUCCESS, "有效行全部成功" 才不会被误读成 100 行都分发) |
| `distribution/service/FileDistRowExecutor.java` | 单行状态机 (单写者, 无乐观锁): RECHECK → (PACK 远端目录去重打包 tar -cf 不压缩) → SOURCE_MD5 (按源缓存) → SKIP_CHECK → MKDIR → PRE_SHELL → TRANSFER (进度双阈值 2s/8MB 回写; 本机源 MessageDigest 随流算 md5; 本机目录 tar -cf - 流式直出) → VERIFY (md5 成功判据, 不符清临时文件) → BACKUP (文件 cp -p / 目录 mv 零拷贝; **在 VERIFY 之后**) → MOVE/UNPACK (校验后才落位) → POST_SHELL (失败标注"文件已落位"); 目录模式 0 字节兜底 (合法目录 tar 也有 ~10KB 头块) + **本机 tar 退出码兜底 (2026-10-21: tar 失败走 stderr, stdout EOF 非异常, 不查退出码则空/截断 tar 因 md5 自洽"成功" — 实测尾斜杠源目录目标落地空目录仍 SUCCESS)**; 行级超时自查不靠 interrupt (§0.11 同族问题); **超时全部动态化 (2026-10-21, `FileDistTimeBudget` 纯函数, max(基本值,动态值) 语义)**: 行 deadline = min(start + max(30min, 15min基底+size/500KB/s), 任务deadline), PACK/SOURCE_MD5 实测尺寸后重算取 max 只延不缩; md5sum 超时 = max(probeTimeout, size/50MB/s) (20GB 必炸 10s probeTimeout 的修复); pack 超时 = max(10min, du估算/20MB/s) |
| `distribution/support/FileDistTimeBudget.java` | 动态超时预算纯函数 (row/pack/md5/task 四个 static, 配套单测锁公式形状): 速度假设 (500KB/s 传输 / 20MB/s 打包 / 50MB/s md5) 是链路质量下限非实测值, 低于它的行按超时失败是预期行为; 任务级 = max(4h, Σ行预算/lanes×1.5), lanes = min(20,行数) — 行排队不耗行级超时但耗任务级 deadline |
| `distribution/service/FileDistRunContext.java` | 任务级运行时上下文: 源 md5/打包产物 future 缓存 (80 行同源只算/打一次), srcPermits (每源主机 Semaphore 8), localPackPermits (本机 tar ≤4), inflight futures, cancelled 标志, packCleanups |
| `distribution/worker/FileDistWorker.java` | mini worker: @Scheduled poll (scheduler-enabled 开关, test profile 关) → 反压看全局信号量剩余许可 → findPending(1) → 派发 distLauncherExecutor (协调线程池 2-4 条); **坑**: @RequiredArgsConstructor 不复制字段 @Qualifier 到构造参数, Executor 类型 7 个候选 bean 靠**参数名=bean 名**兜底 (字段名必须叫 distLauncherExecutor) |
| `distribution/worker/FileDistStartupCleaner.java` | ApplicationRunner 崩溃恢复: RUNNING 行→PENDING (先), RUNNING 任务→PENDING (后); 行状态在 DB → 天然行级续跑 (已终态行不重跑); tmp 残留靠 create/truncate 自愈 |
| `distribution/support/FileDistTemplate.java` | Excel 模板契约常量 + 写出 handler (14 列 + 4 个下拉列 + **4 条示例行** (文件/目录 × 不改名/改名 矩阵) + 说明页 sheet); 下拉值与解析器共用常量 (单一真相源); 示例行带 `(示例)` 后缀由解析侧整行跳过; 模板契约常量 (COLUMN_HEADERS/SAMPLE_ROWS/下拉值/INSTRUCTIONS) 由生产 Controller 与测试共享, 防模板/测试漂移导致导入静默丢行 |
| `distribution/support/FileDistPaths.java` | 平台标记命名族 (`.stoneplus-dist-tmp` (传输临时文件后缀) / `.stoneplus-dist-pack.{taskId}.{目录名}.tar` (源侧打包产物, **必须含目录名** — 同父目录多子目录并发写同一 tar 会交错损坏) / `.stoneplus-dist-unpack.{taskId}.{rowNum}` (目标侧解包暂存, **解包先进暂存再整体 mv 落位** — 直接解到父目录会覆盖同路径源目录, mv 改名变成"移动"而非"复制") / `{名称}.stoneplus-dist-bak.{毫秒时间戳}` (备份标记, 备份不参与目标已存在判定)) + 路径工具 (预检与行执行器共用一份 parentOf/nameOf/joinPath — 两侧对"父目录/末段名称"理解必须逐字节一致) |
| `distribution/support/DistCommandLog.java` | 行命令日志收集器 ([`ssh-core.md`](ssh-core.md)): 内存累积 → 行终态一次性写 command_log JSON; 用户命令+平台命令全记, stdout/stderr 尾部 8KB 截断; **脱敏只作用 USER 命令** (平台命令是平台拼的路径, 套 -p 规则会把自家 mkdir -p 抹掉); 模式 = terminal/redact 同款最小复制 + 引号值增强 |
| `distribution/{entity,enums,mapper,dto}/` | FileDistTask/FileDistItem (CreateOnlyBaseEntity, 无 version — 行 runner 单写者 + CAS claim 自定义 SQL, Task.java 同一结论); 枚举: TaskStatus(DRAFT 多态)/ItemStatus(INVALID 同池)/SrcLocation(REMOTE/LOCAL)/SrcType(FILE/DIR)/ExistPolicy(目录禁 OVERWRITE)/Stage(含 PARSE/PRECHECK 仅作 fail_stage 值)/ErrorCategory(双侧三要素)/PreflightStatus; Mapper 注解 SQL (claimRunning/submit/cancel/updatePreflight/refreshAfterReimport/resetRunning*); VO records |
| `V22__file_distribution.sql` | 两张自见表: file_dist_task (DRAFT→PENDING→RUNNING→终态, preflight_status/counts/started/finished/duration) + file_dist_item (双侧主机账号 id+IP/用户名快照冗余 / 状态机 status+stage+fail_stage+error_category / src_md5+dst_md5+src_file_size+bytes_transferred+dst_exists+backup_path / command_log mediumtext) |
| `V23__file_dist_item_nullable_business_columns.sql` | **V22 约束缺陷修复**: file_dist_item 业务列放宽为可空 (src_location/src_type/src_path/dst_host_id/dst_account_id/dst_ip/dst_username/dst_path/exist_policy) — 解析失败行 (主机不存在/账号缺失/必填缺失/下拉非法) 以 INVALID 落库, 其业务列合法地为 NULL, V22 却定义成 NOT NULL 导致"填了平台不存在的目标主机"上传即 500 (`Field 'dst_host_id' doesn't have a default value`); 只有结构性列 (id/task_id/row_num/status/create_time/bytes_transferred) 保持 NOT NULL, 完整性由应用层校验链保证 |
| `V24__file_dist_task_name.sql` | file_dist_task 加 `task_name` varchar(128) 可空 (用户可读任务名, 选填; NULL 时前端回退展示 upload_file_name) — 动机: 同一 Excel 建多个任务时无法区分, upload_file_name 是审计线索 (原始文件名), task_name 是用户起的名字 (列表/详情标题) |
| `V25__file_dist_item_dst_parent_exists.sql` | file_dist_item 加 `dst_parent_exists` TINYINT 可空 — 预检三态第二维度: dst_exists=false 时无法区分"父目录在但无同名"与"父目录都不存在" (后者勾创建=平台将 mkdir, 展示"父目录将创建"; 未勾=行无效, 展示"父目录不存在"); NULL=未判定; 预检 probeTarget 入口写入 |
| `common/response/ResultCode.java` 30_14x | `FILE_DIST_TASK_NOT_FOUND` 30_140 / `FILE_DIST_INVALID_STATE` 30_141 (非 DRAFT 提交·非 DRAFT 覆盖重传·终态取消·执行中删除) / `FILE_DIST_IMPORT_INVALID` 30_142 (读不了·无数据行·超行数上限) / `FILE_DIST_PREFLIGHT_REQUIRED` 30_143 (从未预检或预检后行集已变) / `FILE_DIST_NO_EXECUTABLE_ROW` 30_144 (全部 INVALID) / `FILE_DIST_ROW_NOT_FOUND` 30_145 |
| `config/StonePlusProperties.java` `FileDist` 块 | `stone-plus.file-dist.*`: schedulerEnabled(测试关) / threadPoolSize(20=全局并发上限) / queueCapacity(20, **只是时序缓冲不是节流器**) / launcherPoolSize(4=同时执行的任务数) / maxRows(100) / maxFileBytes(20GiB, 2026-10-21 放宽) / sourceHostConcurrency(8) / localPackConcurrency(4) / rowTimeout(30min=基本值floor) / rowOverheadBase(15min) / minTransferSpeed(500KB/s) / packTimeout(10min=floor) / packMinSpeed(20MB/s) / taskTimeout(4h=floor) / md5ReadSpeed(50MB/s) / maxTaskTotalBytes(1TB, ≤0关) / progressInterval(2s) / progressMinBytes(8MB) / workerPollIntervalMs(1000) / backupTimestampZone(默认 Asia/Shanghai, ZoneId 直绑 yml 串, 非法值启动 fail-fast; 备份名时间戳时区, 2026-10-22 前固定 UTC 慢 8h) |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 远端文件管理：[`file.md`](file.md)
- 异步任务与定时调度：[`task-schedule.md`](task-schedule.md)
