package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.entity.ReleaseBatch;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseBatchStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.enums.ReleasePhase;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseBatchMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.support.ReleaseTimeBudget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 发布单执行 harness (SPEC_RELEASE_ROLLBACK_V2 §5.1/§6, v2 两阶段) —
 * 分发段: DRAFT ─distribute(CAS)→ DISTRIBUTING ─全部行 TRANSFER 终态→
 * DISTRIBUTED (全部成功) / DRAFT (有失败, error_message 带计数).
 * 重启段: DISTRIBUTED ─restart(CAS)→ RESTARTING ─批循环 (发布单元并行 +
 * 批内滚动)→ 终态 (deriveFinalStatus 不变). 无 Worker (两段都人工触发;
 * 回滚单自动驱动由 rollback() 直接调 distribute/restart).
 * <p>
 * 批循环 (v2 §6.2/§6.3): 批 = 发布单元, <b>单元间并行</b> (每批一个任务投
 * releaseExecutor; 同机串行与全局信号量约束不变); 批内 <b>滚动</b>:
 * rolling_interval_seconds > 0 时逐台推进 (前一台 VERIFY 通过后等 N 秒),
 * =0 批内全并行. 批内失败不再暂停 (直接落 PARTIAL/FAILED 终态), cancel 语义对齐 v1.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ReleaseExecuteService {

    private final ReleaseTaskMapper taskMapper;
    private final ReleaseBatchMapper batchMapper;
    private final ReleaseItemMapper itemMapper;
    private final ReleaseArtifactMapper artifactMapper;
    private final DistributionRowExecutor distributionExecutor;
    private final RestartRowExecutor restartExecutor;
    private final StonePlusProperties properties;

    /**
     * Spring 注入 ThreadPoolTaskExecutor — 分发行投分发/重启共用池.
     * <b>手写构造器放 @Qualifier, 不用 @RequiredArgsConstructor</b>: Lombok 不复制
     * 字段上的 @Qualifier 到构造参数 (FileDistPreflightService 实证坑).
     * 字段名与 bean 名保持一致 (releaseExecutor / releaseLauncherExecutor) — 双保险.
     */
    @Qualifier("releaseExecutor")
    private final ThreadPoolTaskExecutor releaseExecutor;

    @Qualifier("releaseLauncherExecutor")
    private final ThreadPoolTaskExecutor releaseLauncherExecutor;

    /** 批次池 (与 launcher 池分离 — 协调者 join 等批, 批任务不能在同一个池排队) */
    @Qualifier("releaseBatchExecutor")
    private final ThreadPoolTaskExecutor releaseBatchExecutor;

    /** 全局行级许可 (跨发布单共享) — 许可数 = releaseExecutor 线程数 */
    private final Semaphore globalPermits;
    /** 在途发布单注册表 — 取消/放行/重试端点经此通知协调者与在途行 */
    private final Map<String, ReleaseRunContext> activeRuns = new java.util.concurrent.ConcurrentHashMap<>();

    /** 反压信号 (smoke IT 用): 全局许可耗尽 = 行级并发全占 */
    public boolean hasCapacity() {
        return globalPermits.availablePermits() > 0;
    }

    /** 全局许可余量 (单测用: 精确锁定 acquire/release 配对, 布尔断言盖不住超发) */
    public int globalAvailablePermits() {
        return globalPermits.availablePermits();
    }

    public ReleaseExecuteService(ReleaseTaskMapper taskMapper, ReleaseBatchMapper batchMapper,
                                 ReleaseItemMapper itemMapper, ReleaseArtifactMapper artifactMapper,
                                 DistributionRowExecutor distributionExecutor,
                                 RestartRowExecutor restartExecutor, StonePlusProperties properties,
                                 @Qualifier("releaseExecutor") ThreadPoolTaskExecutor releaseExecutor,
                                 @Qualifier("releaseLauncherExecutor") ThreadPoolTaskExecutor releaseLauncherExecutor,
                                 @Qualifier("releaseBatchExecutor") ThreadPoolTaskExecutor releaseBatchExecutor) {
        this.taskMapper = taskMapper;
        this.batchMapper = batchMapper;
        this.itemMapper = itemMapper;
        this.artifactMapper = artifactMapper;
        this.distributionExecutor = distributionExecutor;
        this.restartExecutor = restartExecutor;
        this.properties = properties;
        this.releaseExecutor = releaseExecutor;
        this.releaseLauncherExecutor = releaseLauncherExecutor;
        this.releaseBatchExecutor = releaseBatchExecutor;
        this.globalPermits = new Semaphore(properties.getRelease().getThreadPoolSize());
    }

    // ============== 分发段 (v2 第一段) ==============

    /**
     * 分发文件 (CAS DRAFT→DISTRIBUTING, 直接派发协调者; 幂等重入: 已 SUCCESS 的行
     * 跳过、FAILED 行复位 PENDING). 服务不中断 — 只传 tmp 不动目标文件.
     */
    public void distribute(String releaseId) {
        ReleaseTask task = taskMapper.selectById(releaseId);
        if (task == null) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "发布单不存在");
        }
        if (task.getStatus() != ReleaseTaskStatus.DRAFT) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "仅草稿发布单可以分发 (当前 " + task.getStatus()
                            + (task.getStatus() == ReleaseTaskStatus.DISTRIBUTED
                                    ? "; 已分发完成, 可直接开始重启" : ")"));
        }
        // I3 互斥 (分发时点重查, 创建时点已查过一次)
        if (taskMapper.countActiveByServiceId(task.getServiceId()) > 0) {
            throw new BusinessException(ResultCode.RELEASE_SERVICE_BUSY,
                    "该服务集已有在途发布单, 请等待其终态后重试");
        }
        List<ReleaseItem> rows = itemMapper.selectByReleaseId(releaseId);
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_EMPTY, "发布单无可执行行");
        }
        if (taskMapper.claimDistributing(releaseId, Instant.now()) == 0) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "发布单状态已变化, 请刷新后重试");
        }
        // 幂等重入: 复位上次分发失败的 FAILED 行为 PENDING — 否则协调者只跑 PENDING
        // 会跳过 FAILED 行, 收口仍判失败再回 DRAFT → 死循环 (评审 P0). 成功行回 DRAFT
        // 时已由 resetDistributedRowsOf 复位, 这里再调是幂等的 (WHERE status='FAILED').
        itemMapper.resetFailedRows(releaseId);
        dispatchCoordinate(releaseId, ReleaseTaskStatus.DRAFT);
        log.info("[release] 分发已开始: releaseId={}, rows={}", releaseId, rows.size());
    }

    // ============== 重启段 (v2 第二段) ==============

    /**
     * 开始重启 (CAS DISTRIBUTED→RESTARTING; I11 分布门: 只有全部分发行 TRANSFER
     * 成功才能重启). 确认文案红线由前端承担 (先停止现有进程).
     */
    public void restart(String releaseId) {
        ReleaseTask task = taskMapper.selectById(releaseId);
        if (task == null) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "发布单不存在");
        }
        if (task.getStatus() != ReleaseTaskStatus.DISTRIBUTED) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "仅分发完成的发布单可以重启 (当前 " + task.getStatus()
                            + "; I11: 重启前须完成全部分发)");
        }
        if (taskMapper.claimRestarting(releaseId) == 0) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "发布单状态已变化, 请刷新后重试");
        }
        dispatchCoordinate(releaseId, ReleaseTaskStatus.DISTRIBUTED);
        log.info("[release] 重启已开始: releaseId={}, rolling={}s",
                releaseId, task.getRollingIntervalSeconds());
    }

    /** 派发协调者到 launcher 池; 拒绝 = CAS 回原等待态 (fallback) 并向用户报繁忙. */
    private void dispatchCoordinate(String releaseId, ReleaseTaskStatus fallbackStatus) {
        try {
            releaseLauncherExecutor.execute(() -> {
                ReleaseTask fresh = taskMapper.selectById(releaseId);
                if (fresh == null) {
                    log.warn("[release] 协调者未启动 (单不存在): releaseId={}", releaseId);
                    return;
                }
                if (fresh.getStatus() != ReleaseTaskStatus.DISTRIBUTING
                        && fresh.getStatus() != ReleaseTaskStatus.RESTARTING) {
                    log.warn("[release] 协调者未启动 (状态 {} 非在途): releaseId={}",
                            fresh.getStatus(), releaseId);
                    return; // 派发前被取消
                }
                coordinate(releaseId, fresh);
            });
        } catch (RejectedExecutionException e) {
            // CAS 回 DRAFT (分发段) 或 DISTRIBUTED (重启段), 用户稍后重试
            if (fallbackStatus == ReleaseTaskStatus.DRAFT) {
                // 只回退本单 — 不调 resetDistributingTasks(): 该 SQL 无 id 条件会把
                // 别的服务集正在分发的单一并打回 DRAFT, 那些单的 finishDistributing CAS 返回 0 卡死
                resetSingleTo(releaseId, "DRAFT");
            } else {
                resetSingleTo(releaseId, "DISTRIBUTED");
            }
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "执行器繁忙, 请稍后重试 (发布单已回到等待状态)");
        }
    }

    /** 单条状态回退 (launcher 拒绝时的 fallback; 按当前段 CAS 精确回退) */
    private void resetSingleTo(String releaseId, String target) {
        var wrapper = new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ReleaseTask>()
                .eq(ReleaseTask::getId, releaseId)
                .in(ReleaseTask::getStatus, ReleaseTaskStatus.DISTRIBUTING, ReleaseTaskStatus.RESTARTING)
                .set(ReleaseTask::getStatus, target);
        taskMapper.update(null, wrapper);
    }

    // ============== 协调者主循环 ==============

    /**
     * 协调者 (launcher 线程): 按 task.currentPhase 分发段/重启段.
     * <p>
     * 崩溃恢复语义 (v2 §5.2): StartupCleaner 分段复位 — 分发段崩溃回 DRAFT
     * (重新分发), 重启段崩溃回 DISTRIBUTED (等人工重按开始重启).
     */
    private void coordinate(String releaseId, ReleaseTask task) {
        if (task.getCurrentPhase() == ReleasePhase.DISTRIBUTION) {
            boolean distributed = coordinateDistribution(releaseId, task);
            // 回滚单创建即自动 drive (SPEC §5.1/§10): 分发成功后自动接续重启,
            // 全程无闸门. 在当前 coord 返回后 dispatch 新协调者 (launcher 池排队等本线程
            // 释放), activeRuns 已由分发段 finally 清掉, 不会抹掉新 ctx.
            if (distributed && task.getKind() == ReleaseTaskKind.ROLLBACK) {
                log.info("[release] 回滚单分发完成, 自动接续重启: releaseId={}", releaseId);
                restart(releaseId);
            }
        } else {
            coordinateRestart(releaseId, task);
        }
    }

    /** 分发段: 全部行并行分发 (双信号量准入) → 统一收口 DISTRIBUTED / 回 DRAFT；返回是否全量成功进 DISTRIBUTED */
    private boolean coordinateDistribution(String releaseId, ReleaseTask task) {
        List<ReleaseItem> allRows = itemMapper.selectByReleaseId(releaseId);
        Duration budget = taskBudgetFor(allRows, 0, true, task);   // 分发段计入制品传输时间
        ReleaseRunContext ctx = new ReleaseRunContext(releaseId, Instant.now().plus(budget),
                properties.getRelease().getHostConcurrency());
        activeRuns.put(releaseId, ctx);
        boolean cancelled = false;
        boolean distributed = false;
        try {
            List<CompletableFuture<Void>> futures = new java.util.ArrayList<>();
            for (ReleaseItem row : allRows) {
                if (ctx.cancelled) {
                    break;
                }
                // 幂等重入: 已 DISTRIBUTED (上次分发成功) 的行跳过; FAILED 行已在
                // distribute() 复位 — 这里只跑 PENDING
                if (row.getStatus() != ReleaseItemStatus.PENDING) {
                    continue;
                }
                try {
                    acquirePermits(row, ctx);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    ctx.cancelled = true;
                    break;
                }
                CompletableFuture<Void> f = submitRow(
                        () -> distributionExecutor.run(row, ctx), row, ctx, "分发");
                futures.add(f);
            }
            waitForRows(ctx, futures);

            // 行终态重查 (runner 已落库) — 收口判定唯一真相源是行表实时值
            int success = 0;
            int failed = 0;
            for (ReleaseItem row : allRows) {
                ReleaseItem fresh = itemMapper.selectById(row.getId());
                if (fresh != null) {
                    row.setStatus(fresh.getStatus());
                }
                if (row.getStatus() == ReleaseItemStatus.DISTRIBUTED) {
                    success++;
                } else if (row.getStatus() == ReleaseItemStatus.FAILED) {
                    failed++;
                }
            }
            if (ctx.cancelled) {
                cancelled = true;
                itemMapper.cancelPendingRows(releaseId);
                taskMapper.cancel(releaseId, Instant.now());
                return false;
            }
            if (failed == 0 && success == allRows.size()) {
                taskMapper.finishDistributing(releaseId, "DISTRIBUTED", null);
                distributed = true;
                log.info("[release] 分发完成 (待重启): releaseId={}, rows={}", releaseId, success);
            } else {
                // 有失败 → 回 DRAFT, 失败行可重新分发 (distribute 幂等重入)
                itemMapper.resetDistributedRowsOf(releaseId);   // 成功行也回 PENDING (整体重分发一致性)
                taskMapper.finishDistributing(releaseId, "DRAFT",
                        "分发有 " + failed + " 行失败, 已回草稿; 修复后可重新分发 (成功行将幂等跳过)");
                log.info("[release] 分发有失败, 回 DRAFT: releaseId={}, failed={}", releaseId, failed);
            }
        } catch (RuntimeException e) {
            log.error("[release] 分发协调未预期异常, 兜底回 DRAFT: releaseId={}", releaseId, e);
            itemMapper.resetDistributedRowsOf(releaseId);
            taskMapper.finishDistributing(releaseId, "DRAFT", "分发异常中断: " + e.getMessage());
        } finally {
            activeRuns.remove(releaseId);
        }
        return distributed;
    }

    /**
     * 重启段补分发 (重试/崩溃重入) — PENDING 行并行走分发行执行器 (双信号量准入同分发段):
     * tmp 已被 REPLACE 消费的行重传重建; tmp 完好行指纹短路零传输; RESTORE 行免传输直接
     * DISTRIBUTED. 失败行留 FAILED — 批循环喂行过滤掉, 批收口判 FAILED → PAUSE (与分发段同语义).
     */
    private void redistributePendingRows(List<ReleaseItem> pendingRows, ReleaseRunContext ctx) {
        List<CompletableFuture<Void>> futures = new java.util.ArrayList<>();
        for (ReleaseItem row : pendingRows) {
            if (ctx.cancelled) {
                break;
            }
            try {
                acquirePermits(row, ctx);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ctx.cancelled = true;
                break;
            }
            CompletableFuture<Void> f = submitRow(
                    () -> distributionExecutor.run(row, ctx), row, ctx, "补分发");
            futures.add(f);
        }
        waitForRows(ctx, futures);
    }

    /**
     * 重启段: 批循环 (v2 §6.2 单元间并行 + §6.3 批内滚动) → 汇总.
     * 与 v1 差异: 逐批串行等待改为每批一个任务并行推进, 全部终态后统一 summarize.
     */
    private void coordinateRestart(String releaseId, ReleaseTask task) {
        List<ReleaseBatch> batches = batchMapper.selectByReleaseId(releaseId);
        List<ReleaseItem> allRows = itemMapper.selectByReleaseId(releaseId);
        Instant start = task.getStartedAt() != null ? task.getStartedAt() : Instant.now();
        int interval = task.getRollingIntervalSeconds() == null ? 0 : task.getRollingIntervalSeconds();
        // 重试/崩溃重入存在待补分发行 (PENDING) — 行预算须计入传输时间, 否则大包补分发先撞死线
        boolean hasRedistRows = allRows.stream()
                .anyMatch(r -> r.getStatus() == ReleaseItemStatus.PENDING);
        Duration budget = taskBudgetFor(allRows, interval * batches.size(), hasRedistRows, task);
        ReleaseRunContext ctx = new ReleaseRunContext(releaseId, Instant.now().plus(budget),
                properties.getRelease().getHostConcurrency());
        activeRuns.put(releaseId, ctx);
        boolean cancelled = false;
        try {
            // ---- 补分发 (重试/崩溃重入): PENDING 行统一重走分发行执行器重建 tmp ----
            // 已过 REPLACE 的行 tmp 被 mv 消费, 直接重启必在 REPLACE 二次失败
            // (「重跑从 STOP 进, 幂等」只对 STOP/BACKUP 成立 — 2026-11-25 dev 实证死循环).
            // DistributionRowExecutor 幂等: tmp 完好指纹一致 → 跳过传输; RESTORE 行直接置
            // DISTRIBUTED; 补分发失败行留 FAILED, 由批收口判 PAUSE (与分发段同语义).
            List<ReleaseItem> pendingRows = allRows.stream()
                    .filter(r -> r.getStatus() == ReleaseItemStatus.PENDING).toList();
            if (!pendingRows.isEmpty()) {
                log.info("[release] 重启段补分发 (重试行 tmp 重建): releaseId={}, rows={}",
                        releaseId, pendingRows.size());
                redistributePendingRows(pendingRows, ctx);
                allRows = itemMapper.selectByReleaseId(releaseId);   // 行状态/解析结论已变, 重新装载
            }
            // effectively-final 快照 (批任务 lambda 捕获; 补分发后行状态/解析结论以重载为准)
            List<ReleaseItem> restartRows = allRows;
            List<CompletableFuture<Boolean>> batchFutures = new java.util.ArrayList<>();
            for (ReleaseBatch batch : batches) {
                if (ctx.cancelled) {
                    cancelled = true;
                    break;
                }
                if (batch.getStatus() != ReleaseBatchStatus.PENDING) {
                    continue;   // DONE/SKIPPED 跳过 (断点续跑)
                }
                // 启动批次: RUNNING 置位后并行推进 (单元间并发 — P10)
                batch.setStatus(ReleaseBatchStatus.RUNNING);
                batch.setStartedAt(Instant.now());
                batchMapper.updateById(batch);
                // 批任务投独立批次池 — 不能投 launcher 池 (协调者占 launcher 线程 join 等批,
                // 同池会自锁/拒绝 → 健康单被兜底误判失败; 评审 P0 实证)
                CompletableFuture<Boolean> bf = CompletableFuture.supplyAsync(
                        () -> runBatch(batch, restartRows, ctx, task, interval), releaseBatchExecutor);
                batchFutures.add(bf);
            }
            // 全部批次终态后统一收口 (单元间并行; 闸门语义按批内结果判定)
            CompletableFuture.allOf(batchFutures.toArray(CompletableFuture[]::new)).join();
            if (ctx.cancelled) {
                cancelled = true;
                skipRemainingBatches(batches);
            } else {
                // 批终态兜底: runBatch 异常未收口的 RUNNING 批判 FAILED
                // (批内失败不再暂停 — 失败行留 FAILED, 由 summarize 落 PARTIAL/FAILED 终态)
                for (ReleaseBatch batch : batches) {
                    ReleaseBatch fresh = batchMapper.selectById(batch.getId());
                    if (fresh != null && fresh.getStatus() == ReleaseBatchStatus.RUNNING) {
                        fresh.setStatus(ReleaseBatchStatus.FAILED);
                        fresh.setFinishedAt(Instant.now());
                        batchMapper.updateById(fresh);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.error("[release] 重启批循环未预期异常, 兜底汇总: releaseId={}", releaseId, e);
        } finally {
            activeRuns.remove(releaseId);
            summarize(releaseId, ctx, cancelled, start);
        }
    }

    /**
     * 批执行 (发布单元): 喂 PENDING 行 → 等全部行终态 → 批终态落库.
     * 滚动语义 (§6.3): interval=0 批内全并行; >0 逐台串行 + 前一台终态后 sleep N 秒.
     * 返回批内是否有 FAILED 行.
     */
    private boolean runBatch(ReleaseBatch batch, List<ReleaseItem> allRows, ReleaseRunContext ctx,
                             ReleaseTask task, int intervalSeconds) {
        String batchId = batch.getId();
        // 重启段喂行: PENDING (首轮/重试) + DISTRIBUTED (分发完成的行, v2 两段的衔接态)
        List<ReleaseItem> batchRows = allRows.stream()
                .filter(r -> batchId.equals(r.getBatchId())
                        && (r.getStatus() == ReleaseItemStatus.PENDING
                        || r.getStatus() == ReleaseItemStatus.DISTRIBUTED))
                .toList();
        List<CompletableFuture<Void>> futures = new java.util.ArrayList<>();
        try {
            if (intervalSeconds <= 0) {
                // 并行: 逐行准入后投池 (v1 行为)
                for (ReleaseItem row : batchRows) {
                    if (ctx.cancelled) {
                        break;
                    }
                    try {
                        acquirePermits(row, ctx);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        ctx.cancelled = true;
                        break;
                    }
                    futures.add(launchRow(row, ctx));
                }
            } else {
                // 滚动: 逐台推进 — 前一台行终态后等 N 秒再准入下一台
                for (ReleaseItem row : batchRows) {
                    if (ctx.cancelled) {
                        break;
                    }
                    try {
                        acquirePermits(row, ctx);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        ctx.cancelled = true;
                        break;
                    }
                    CompletableFuture<Void> f = launchRow(row, ctx);
                    futures.add(f);
                    try {
                        f.get(1, TimeUnit.SECONDS);   // 等本台终态 (行级超时兜底)
                    } catch (TimeoutException te) {
                        waitForRows(ctx, List.of(f));   // 行慢 — 继续等完再滚
                    } catch (ExecutionException ee) {
                        log.error("[release] 滚动行 future 意外异常: rowNum={}", row.getRowNum(), ee);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        ctx.cancelled = true;
                        break;
                    }
                    ReleaseItem fresh = itemMapper.selectById(row.getId());
                    if (fresh != null && fresh.getStatus() == ReleaseItemStatus.FAILED) {
                        break;   // 滚动语义: 失败即停止向本单元后续实例滚动 (爆炸半径 1 台)
                    }
                    if (!ctx.cancelled && intervalSeconds > 0) {
                        io.github.alablan.stoneplus.release.service.ReleaseRowSignals.sleepPublic(intervalSeconds * 1000L);
                    }
                    ctx.checkCancel();
                }
            }
            waitForRows(ctx, futures);
        } finally {
            // 批终态重查与落库 (行 runner 已把 FAILED/DISTRIBUTED 落库)
            boolean hasFailed = false;
            boolean allDistributedOrTerminal = true;
            for (ReleaseItem row : allRows) {
                if (!batchId.equals(row.getBatchId())) {
                    continue;
                }
                ReleaseItem fresh = itemMapper.selectById(row.getId());
                if (fresh != null) {
                    row.setStatus(fresh.getStatus());
                }
                if (row.getStatus() == ReleaseItemStatus.FAILED) {
                    hasFailed = true;
                }
                if (!row.getStatus().isTerminal() && row.getStatus() != ReleaseItemStatus.SUCCESS
                        && row.getStatus() != ReleaseItemStatus.DISTRIBUTED) {
                    allDistributedOrTerminal = false;
                }
            }
            batch.setStatus(hasFailed ? ReleaseBatchStatus.FAILED
                    : (allDistributedOrTerminal ? ReleaseBatchStatus.DONE : ReleaseBatchStatus.FAILED));
            batch.setFinishedAt(Instant.now());
            batchMapper.updateById(batch);
            return hasFailed;
        }
    }

    /**
     * 行任务提交 (三处提交点共用) — <b>契约: 调用方已 acquire 成功</b>, 本方法负责许可归还.
     * <p>
     * <b>归还必须绑在 runnable 的 finally, 不能绑 future 完成回调</b>: cancel(future)
     * 会让 whenComplete 立即触发, 但 JDK 的 {@code cancel(true)} 不中断已在跑的任务,
     * runnable 仍在 SSH 中操作远端. 若归还绑在 whenComplete 上, 许可会在任务仍活着时
     * 被提前归还 → 协调者立刻准入新行到同一主机槽位 → 僵尸任务与新任务并发操作同一台机器.
     * <p>
     * 两条归还路径互斥且缺一不可:
     * ① 提交成功 → runnable 的 finally (覆盖正常/异常/取消后任务自查退出);
     * ② 提交被拒 (RejectedExecutionException) → runnable 从未执行、finally 不会跑,
     * 必须在此当场归还, 否则该行全局+主机许可永久泄漏.
     *
     * @param task  行执行任务 (分发行 / 重启行)
     * @param label 日志标签 (分发 / 补分发 / 重启)
     */
    CompletableFuture<Void> submitRow(Runnable task, ReleaseItem row,
                                      ReleaseRunContext ctx, String label) {
        CompletableFuture<Void> f;
        try {
            f = CompletableFuture.runAsync(() -> {
                try {
                    task.run();
                } finally {
                    // 许可归还绑定任务真实生命周期 — cancel(future) 不能提前释放
                    releasePermits(row, ctx);
                }
            }, releaseExecutor);
        } catch (RejectedExecutionException e) {
            // runnable 从未执行 → finally 不会跑, 必须在此归还, 否则许可泄漏
            releasePermits(row, ctx);
            log.error("[release] {}行任务提交被拒: releaseId={}, rowNum={}",
                    label, ctx.releaseId, row.getRowNum(), e);
            throw e;
        }
        ctx.inflight.add(f);
        f.whenComplete((v, e) -> {
            ctx.inflight.remove(f);
            // 取消/超时导致的 CancellationException 是预期路径, 不打 error 误导排查
            if (e != null && !(e instanceof CancellationException)) {
                log.error("[release] {}行 future 意外完成异常: releaseId={}, rowNum={}",
                        label, ctx.releaseId, row.getRowNum(), e);
            }
        });
        return f;
    }

    private CompletableFuture<Void> launchRow(ReleaseItem row, ReleaseRunContext ctx) {
        return submitRow(() -> restartExecutor.run(row, ctx), row, ctx, "重启");
    }

    // ============== 准入 (双信号量) ==============

    /**
     * 双信号量准入 — 顺序刻意「先主机后全局」: 等全局许可的行只占本机 1 个槽位,
     * 不阻塞同机其他行进入主机队列, 也无循环等待 (对齐 file-dist acquirePermits).
     */
    void acquirePermits(ReleaseItem row, ReleaseRunContext ctx) throws InterruptedException {
        Semaphore hostPermit = ctx.hostPermit(row.getHostId());
        hostPermit.acquire();
        try {
            globalPermits.acquire();
        } catch (InterruptedException e) {
            hostPermit.release();
            throw e;
        }
    }

    /** 逆序释放 (先全局后主机 — 与获取顺序对称) */
    private void releasePermits(ReleaseItem row, ReleaseRunContext ctx) {
        globalPermits.release();
        Semaphore hostPermit = ctx.hostPermits.get(row.getHostId());
        if (hostPermit != null) {
            hostPermit.release();
        }
    }

    /** 等行集全部终态 (1s 心跳); 任务级超时 → 未终态行标 TIMEOUT + 尽力中断在途行. */
    private void waitForRows(ReleaseRunContext ctx, List<CompletableFuture<Void>> futures) {
        if (futures.isEmpty()) {
            return;
        }
        CompletableFuture<Void> all = CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
        while (true) {
            try {
                all.get(1, TimeUnit.SECONDS);
                return;
            } catch (ExecutionException ee) {
                log.error("[release] 行 future 意外完成异常: releaseId={}", ctx.releaseId, ee);
                return;
            } catch (TimeoutException te) {
                if (Instant.now().isAfter(ctx.deadline)) {
                    log.error("[release] 发布单级超时: releaseId={}, 在途行 {} 个", ctx.releaseId, futures.size());
                    for (CompletableFuture<Void> f : futures) {
                        f.cancel(true);
                    }
                    markNonTerminalRows(ctx.releaseId, false, "发布单超时, 未执行完成");
                    return;
                }
                // 1s 心跳继续等 (取消由 cancel() 翻 ctx.cancelled, 行内自查退出)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ctx.cancelled = true;
                for (CompletableFuture<Void> f : futures) {
                    f.cancel(true);
                }
                markNonTerminalRows(ctx.releaseId, true, null);
                return;
            }
        }
    }

    // ============== cancel ==============

    /**
     * 三层取消: ① CAS task cancel (三在途态 → CANCELLED) → ② ctx.cancelled +
     * interrupt 在途行 → ③ cancelPendingRows + 未跑批整批 SKIPPED.
     */
    public void cancel(String releaseId) {
        if (taskMapper.cancel(releaseId, Instant.now()) == 0) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "发布单不在可取消状态 (仅分发中/待重启/重启中的发布单可以取消)");
        }
        ReleaseRunContext ctx = activeRuns.get(releaseId);
        if (ctx != null) {
            ctx.cancelled = true;
            for (java.util.concurrent.Future<?> f : ctx.inflight) {
                f.cancel(true);
            }
        }
        // ctx == null = 单还在停等态 (无协调者): 行在此统一收口
        itemMapper.cancelPendingRows(releaseId);
        skipRemainingBatches(batchMapper.selectByReleaseId(releaseId));
        log.info("[release] 发布单已取消: releaseId={}", releaseId);
    }

    // ============== 汇总 ==============

    /** 单终态判定: 取消优先 (哪怕部分行已成功); 全跳过 = SUCCESS. */
    static ReleaseTaskStatus deriveFinalStatus(boolean cancelled, int success, int failed, int skipped) {
        if (cancelled) {
            return ReleaseTaskStatus.CANCELLED;
        }
        if (failed == 0) {
            return ReleaseTaskStatus.SUCCESS;
        }
        if (success == 0 && skipped == 0) {
            return ReleaseTaskStatus.FAILED;
        }
        return ReleaseTaskStatus.PARTIAL;
    }

    private void summarize(String releaseId, ReleaseRunContext ctx, boolean cancelled, Instant start) {
        // 兜底: 任何因竞态/打断留在非终态的行在此收口
        markNonTerminalRows(releaseId, cancelled, cancelled ? null : "发布单已结束, 该行未执行");

        List<ReleaseItem> rows = itemMapper.selectByReleaseId(releaseId);
        Map<ReleaseItemStatus, Long> counts = rows.stream()
                .collect(Collectors.groupingBy(ReleaseItem::getStatus, Collectors.counting()));
        int success = counts.getOrDefault(ReleaseItemStatus.SUCCESS, 0L).intValue();
        int failed = counts.getOrDefault(ReleaseItemStatus.FAILED, 0L).intValue();
        int skipped = counts.getOrDefault(ReleaseItemStatus.SKIPPED, 0L).intValue();
        int cancelledCount = counts.getOrDefault(ReleaseItemStatus.CANCELLED, 0L).intValue();

        ReleaseTaskStatus status = deriveFinalStatus(cancelled || ctx.cancelled, success, failed, skipped);
        long durationMs = Duration.between(start, Instant.now()).toMillis();
        taskMapper.markFinished(releaseId, status, success, failed, skipped, cancelledCount,
                null, Instant.now(), durationMs);
        backfillRolledBackByIfNeeded(taskMapper, releaseId, status);
        log.info("[release] 发布单完成: releaseId={}, status={}, success={}, failed={}, skipped={}, cancelled={}, elapsedMs={}",
                releaseId, status, success, failed, skipped, cancelledCount, durationMs);
    }

    /**
     * 被回滚徽标回填 (I5 只写一次) — 回滚单 SUCCESS 后回填源单 rolled_back_by.
     */
    static void backfillRolledBackByIfNeeded(ReleaseTaskMapper taskMapper, String releaseId,
                                             ReleaseTaskStatus finalStatus) {
        if (finalStatus != ReleaseTaskStatus.SUCCESS) {
            return;
        }
        ReleaseTask done = taskMapper.selectById(releaseId);
        if (done == null || done.getKind() != ReleaseTaskKind.ROLLBACK || done.getSourceReleaseId() == null) {
            return;
        }
        int updated = taskMapper.backfillRolledBackBy(done.getSourceReleaseId(), releaseId);
        log.info("[release] 源单已被回滚: sourceId={}, rollbackTaskId={}", done.getSourceReleaseId(), releaseId);
        if (updated == 0) {
            log.warn("[release] rolled_back_by 回填 0 行 (源单不存在或已被标记): sourceId={}", done.getSourceReleaseId());
        }
    }

    /** 取消后未跑批整批 SKIPPED (非 PENDING 批不碰 — RUNNING 批由行收尾) */
    private void skipRemainingBatches(List<ReleaseBatch> batches) {
        for (ReleaseBatch batch : batches) {
            if (batch.getStatus() == ReleaseBatchStatus.PENDING) {
                batch.setStatus(ReleaseBatchStatus.SKIPPED);
                batch.setFinishedAt(Instant.now());
                batchMapper.updateById(batch);
            }
        }
    }

    private void markNonTerminalRows(String releaseId, boolean asCancelled, String message) {
        for (ReleaseItem row : itemMapper.selectByReleaseId(releaseId)) {
            if (row.getStatus() == ReleaseItemStatus.PENDING || row.getStatus() == ReleaseItemStatus.RUNNING
                    || row.getStatus() == ReleaseItemStatus.DISTRIBUTED) {
                row.setStatus(asCancelled ? ReleaseItemStatus.CANCELLED : ReleaseItemStatus.FAILED);
                if (!asCancelled) {
                    row.setErrorCategory(ReleaseErrorCategory.TIMEOUT);
                    row.setErrorMessage(message);
                }
                itemMapper.updateById(row);
            }
        }
    }

    /**
     * 任务级 deadline = max(taskTimeout, Σ 行预算 / lanes × 1.5) + 批数×interval.
     * v2: 滚动间隔计入 (§6.3 — 长间隔大批次不被单级 deadline 砍掉误标 TIMEOUT);
     * 两段共通: PENDING + DISTRIBUTED 行都计价 (重启段行是 DISTRIBUTED 态).
     *
     * @param withTransfer 分发段=true 计入制品传输 (size=包 totalSize, 与行级 rowDeadlineOf 一致);
     *                     重启段=false 无传输段 (size 恒 null). 评审 P1: 之前两段都传 null,
     *                     分发段任务级预算不含传输 → 大包多行在 6h floor 下仍会提前 TIMEOUT.
     */
    private Duration taskBudgetFor(List<ReleaseItem> rows, long extraIntervalMs, boolean withTransfer,
                                   ReleaseTask task) {
        List<Long> rowSizes = rows.stream()
                .filter(r -> r.getStatus() == ReleaseItemStatus.PENDING
                        || r.getStatus() == ReleaseItemStatus.DISTRIBUTED)
                .map(r -> withTransfer ? artifactSizeOf(r) : null)
                .toList();
        // 停止观察窗: 单级显式值优先, 空=跟随配置 (rowBudget 内部回退)
        Duration base = ReleaseTimeBudget.taskBudget(properties.getRelease(), properties.getProcess(),
                rowSizes, task == null ? null : task.getStopObserveSeconds());
        return extraIntervalMs > 0
                ? base.plusMillis(extraIntervalMs * 1000L) : base;
    }

    /** 分发行的制品尺寸 (包 totalSize; 制品缺失/null 按无尺寸退化) */
    private Long artifactSizeOf(ReleaseItem row) {
        if (row.getToArtifactId() == null) {
            return null;
        }
        var artifact = artifactMapper.selectById(row.getToArtifactId());
        return artifact == null ? null : artifact.getTotalSize();
    }
}
