package io.github.alablan.stoneplus.restart.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.service.ReleaseRowSignals;
import io.github.alablan.stoneplus.release.support.ReleaseTimeBudget;
import io.github.alablan.stoneplus.restart.entity.RestartBatch;
import io.github.alablan.stoneplus.restart.entity.RestartItem;
import io.github.alablan.stoneplus.restart.entity.RestartTask;
import io.github.alablan.stoneplus.restart.enums.RestartBatchStatus;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;
import io.github.alablan.stoneplus.restart.mapper.RestartBatchMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartItemMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartTaskMapper;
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
 * 重启单执行 harness (SPEC_RESTART §4, 单段模型) — 镜像 {@code ReleaseExecuteService}
 * 的重启段 (批循环 + 双信号量 + 三层取消 + 汇总), 删分发段/补分发/回滚驱动/两段 CAS.
 * <p>
 * DRAFT ─start(CAS)→ RUNNING ─批循环 (重启单元并行 + 批内滚动)→ 终态. 无 Worker
 * (人工触发); 取消/超时语义对齐发版.
 * <p>
 * 线程池三件套 (releaseExecutor/releaseLauncherExecutor/releaseBatchExecutor) 与
 * 发版共用 — 行任务同型 (1 SSH 连接 + MINA 阻塞), 池化语义一致; 双反压各自独立:
 * 本域 globalPermits 许可数 = 同一线程池线程数 (发版域有自己的同款信号量, 互不计数;
 * 两域同时执行时行任务在共享池排队, 由池队列兜底).
 * <p>
 * 崩溃恢复: RestartStartupCleaner 把 RUNNING 单回 DRAFT、行回 PENDING, 重按
 * 「开始重启」即续跑 — 行执行器状态门天然自愈 (已 STOPPED 的实例 STOP 步 no-op
 * 直达 START; 已 ACTIVE 的实例 START 步 no-op 直达 VERIFY).
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class RestartExecuteService {

    private final RestartTaskMapper taskMapper;
    private final RestartBatchMapper batchMapper;
    private final RestartItemMapper itemMapper;
    private final RestartRowRunner rowRunner;
    private final StonePlusProperties properties;

    /**
     * Spring 注入 ThreadPoolTaskExecutor — 与发版共用行/launcher/批三池.
     * <b>手写构造器放 @Qualifier, 不用 @RequiredArgsConstructor</b>: Lombok 不复制
     * 字段上的 @Qualifier 到构造参数 (仓库实证坑). 字段名与 bean 名保持一致 — 双保险.
     */
    @Qualifier("releaseExecutor")
    private final ThreadPoolTaskExecutor releaseExecutor;

    @Qualifier("releaseLauncherExecutor")
    private final ThreadPoolTaskExecutor releaseLauncherExecutor;

    /** 批次池 (与 launcher 池分离 — 协调者 join 等批, 批任务不能在同一个池排队) */
    @Qualifier("releaseBatchExecutor")
    private final ThreadPoolTaskExecutor releaseBatchExecutor;

    /** 本域全局行级许可 (跨重启单共享) — 许可数 = releaseExecutor 线程数 */
    private final Semaphore globalPermits;
    /** 在途重启单注册表 — 取消端点经此通知协调者与在途行 */
    private final Map<String, RestartRunContext> activeRuns = new java.util.concurrent.ConcurrentHashMap<>();

    public RestartExecuteService(RestartTaskMapper taskMapper, RestartBatchMapper batchMapper,
                                 RestartItemMapper itemMapper, RestartRowRunner rowRunner,
                                 StonePlusProperties properties,
                                 @Qualifier("releaseExecutor") ThreadPoolTaskExecutor releaseExecutor,
                                 @Qualifier("releaseLauncherExecutor") ThreadPoolTaskExecutor releaseLauncherExecutor,
                                 @Qualifier("releaseBatchExecutor") ThreadPoolTaskExecutor releaseBatchExecutor) {
        this.taskMapper = taskMapper;
        this.batchMapper = batchMapper;
        this.itemMapper = itemMapper;
        this.rowRunner = rowRunner;
        this.properties = properties;
        this.releaseExecutor = releaseExecutor;
        this.releaseLauncherExecutor = releaseLauncherExecutor;
        this.releaseBatchExecutor = releaseBatchExecutor;
        this.globalPermits = new Semaphore(properties.getRelease().getThreadPoolSize());
    }

    // ============== 开始重启 (单段唯一执行门) ==============

    /**
     * 开始重启 (CAS DRAFT→RUNNING; I3-R 互斥在 Service 创建/此处双时点校验).
     * 确认文案红线由前端承担 (先停止现有进程).
     */
    public void start(String restartId) {
        RestartTask task = taskMapper.selectById(restartId);
        if (task == null) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE, "重启单不存在");
        }
        if (task.getStatus() != RestartTaskStatus.DRAFT) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE,
                    "仅草稿重启单可以开始重启 (当前 " + task.getStatus() + ")");
        }
        if (taskMapper.claimRunning(restartId, Instant.now()) == 0) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE, "重启单状态已变化, 请刷新后重试");
        }
        dispatchCoordinate(restartId);
        log.info("[restart] 重启已开始: restartId={}, rolling={}s",
                restartId, task.getRollingIntervalSeconds());
    }

    /** 派发协调者到 launcher 池; 拒绝 = CAS 回 DRAFT (fallback) 并向用户报繁忙. */
    private void dispatchCoordinate(String restartId) {
        try {
            releaseLauncherExecutor.execute(() -> {
                RestartTask fresh = taskMapper.selectById(restartId);
                if (fresh == null) {
                    log.warn("[restart] 协调者未启动 (单不存在): restartId={}", restartId);
                    return;
                }
                if (fresh.getStatus() != RestartTaskStatus.RUNNING) {
                    log.warn("[restart] 协调者未启动 (状态 {} 非在途): restartId={}",
                            fresh.getStatus(), restartId);
                    return; // 派发前被取消
                }
                coordinate(restartId);
            });
        } catch (RejectedExecutionException e) {
            // CAS 回 DRAFT, 用户稍后重试 (只回退本单)
            var wrapper = new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RestartTask>()
                    .eq(RestartTask::getId, restartId)
                    .eq(RestartTask::getStatus, RestartTaskStatus.RUNNING)
                    .set(RestartTask::getStatus, RestartTaskStatus.DRAFT.name());
            taskMapper.update(null, wrapper);
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE,
                    "执行器繁忙, 请稍后重试 (重启单已回到草稿)");
        }
    }

    // ============== 协调者主循环 ==============

    /** 协调者 (launcher 线程): 批循环 (单元间并行 + 批内滚动) → 汇总. */
    private void coordinate(String restartId) {
        RestartTask task = taskMapper.selectById(restartId);
        if (task == null) {
            log.warn("[restart] 协调者退出 (单已删除): restartId={}", restartId);
            return;
        }
        List<RestartBatch> batches = batchMapper.selectByRestartId(restartId);
        List<RestartItem> allRows = itemMapper.selectByRestartId(restartId);
        Instant start = task.getStartedAt() != null ? task.getStartedAt() : Instant.now();
        int interval = task.getRollingIntervalSeconds() == null ? 0 : task.getRollingIntervalSeconds();
        Duration budget = taskBudgetFor(allRows, (long) interval * batches.size(), task);
        RestartRunContext ctx = new RestartRunContext(restartId, Instant.now().plus(budget),
                properties.getRelease().getHostConcurrency());
        activeRuns.put(restartId, ctx);
        boolean cancelled = false;
        try {
            List<CompletableFuture<Boolean>> batchFutures = new java.util.ArrayList<>();
            for (RestartBatch batch : batches) {
                if (ctx.cancelled) {
                    cancelled = true;
                    break;
                }
                if (batch.getStatus() != RestartBatchStatus.PENDING) {
                    continue;   // DONE/SKIPPED 跳过 (断点续跑)
                }
                // 启动批次: RUNNING 置位后并行推进 (单元间并发)
                batch.setStatus(RestartBatchStatus.RUNNING);
                batch.setStartedAt(Instant.now());
                batchMapper.updateById(batch);
                // 批任务投独立批次池 — 不能投 launcher 池 (协调者占 launcher 线程 join 等批,
                // 同池会自锁/拒绝 → 健康单被兜底误判失败; 发版评审 P0 实证)
                CompletableFuture<Boolean> bf = CompletableFuture.supplyAsync(
                        () -> runBatch(batch, allRows, ctx, task, interval), releaseBatchExecutor);
                batchFutures.add(bf);
            }
            // 全部批次终态后统一收口 (单元间并行)
            CompletableFuture.allOf(batchFutures.toArray(CompletableFuture[]::new)).join();
            if (ctx.cancelled) {
                cancelled = true;
                skipRemainingBatches(batches);
            } else {
                // 批终态兜底: runBatch 异常未收口的 RUNNING 批判 FAILED
                for (RestartBatch batch : batches) {
                    RestartBatch fresh = batchMapper.selectById(batch.getId());
                    if (fresh != null && fresh.getStatus() == RestartBatchStatus.RUNNING) {
                        fresh.setStatus(RestartBatchStatus.FAILED);
                        fresh.setFinishedAt(Instant.now());
                        batchMapper.updateById(fresh);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.error("[restart] 批循环未预期异常, 兜底汇总: restartId={}", restartId, e);
        } finally {
            activeRuns.remove(restartId);
            summarize(restartId, ctx, cancelled, start);
        }
    }

    /**
     * 批执行 (重启单元): 喂 PENDING 行 → 等全部行终态 → 批终态落库.
     * 滚动语义: interval=0 批内全并行; >0 逐台串行 + 前一台终态后 sleep N 秒.
     * 返回批内是否有 FAILED 行.
     */
    private boolean runBatch(RestartBatch batch, List<RestartItem> allRows, RestartRunContext ctx,
                             RestartTask task, int intervalSeconds) {
        String batchId = batch.getId();
        List<RestartItem> batchRows = allRows.stream()
                .filter(r -> batchId.equals(r.getBatchId())
                        && r.getStatus() == RestartItemStatus.PENDING)
                .toList();
        List<CompletableFuture<Void>> futures = new java.util.ArrayList<>();
        try {
            if (intervalSeconds <= 0) {
                // 并行: 逐行准入后投池
                for (RestartItem row : batchRows) {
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
                for (RestartItem row : batchRows) {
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
                        log.error("[restart] 滚动行 future 意外异常: rowNum={}", row.getRowNum(), ee);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        ctx.cancelled = true;
                        break;
                    }
                    RestartItem fresh = itemMapper.selectById(row.getId());
                    if (fresh != null && fresh.getStatus() == RestartItemStatus.FAILED) {
                        break;   // 滚动语义: 失败即停止向本单元后续实例滚动 (爆炸半径 1 台)
                    }
                    if (!ctx.cancelled && intervalSeconds > 0) {
                        ReleaseRowSignals.sleepPublic(intervalSeconds * 1000L);
                    }
                    ctx.checkCancel();
                }
            }
            waitForRows(ctx, futures);
        } finally {
            // 批终态重查与落库 (行 runner 已把 FAILED/SUCCESS 落库)
            boolean hasFailed = false;
            boolean allTerminalOrSuccess = true;
            for (RestartItem row : allRows) {
                if (!batchId.equals(row.getBatchId())) {
                    continue;
                }
                RestartItem fresh = itemMapper.selectById(row.getId());
                if (fresh != null) {
                    row.setStatus(fresh.getStatus());
                }
                if (row.getStatus() == RestartItemStatus.FAILED) {
                    hasFailed = true;
                }
                if (!row.getStatus().isTerminal() && row.getStatus() != RestartItemStatus.SUCCESS) {
                    allTerminalOrSuccess = false;
                }
            }
            batch.setStatus(hasFailed ? RestartBatchStatus.FAILED
                    : (allTerminalOrSuccess ? RestartBatchStatus.DONE : RestartBatchStatus.FAILED));
            batch.setFinishedAt(Instant.now());
            batchMapper.updateById(batch);
            return hasFailed;
        }
    }

    private CompletableFuture<Void> launchRow(RestartItem row, RestartRunContext ctx) {
        CompletableFuture<Void> f;
        try {
            f = CompletableFuture.runAsync(() -> {
                try {
                    rowRunner.run(row, ctx);
                } finally {
                    // 许可归还绑定任务真实生命周期 — cancel(future) 不能提前释放
                    // (发版域实证: 归还绑 whenComplete 会在任务仍在 SSH 时提前归还)
                    releasePermits(row, ctx);
                }
            }, releaseExecutor);
        } catch (RejectedExecutionException e) {
            // runnable 从未执行 → finally 不会跑, 必须在此归还, 否则许可泄漏
            releasePermits(row, ctx);
            log.error("[restart] 行任务提交被拒: restartId={}, rowNum={}",
                    ctx.restartId, row.getRowNum(), e);
            throw e;
        }
        ctx.inflight.add(f);
        f.whenComplete((v, e) -> {
            ctx.inflight.remove(f);
            // 取消/超时导致的 CancellationException 是预期路径, 不打 error 误导排查
            if (e != null && !(e instanceof CancellationException)) {
                log.error("[restart] 行 future 意外完成异常: restartId={}, rowNum={}",
                        ctx.restartId, row.getRowNum(), e);
            }
        });
        return f;
    }

    // ============== 准入 (双信号量) ==============

    /**
     * 双信号量准入 — 顺序刻意「先主机后全局」: 等全局许可的行只占本机 1 个槽位,
     * 不阻塞同机其他行进入主机队列, 也无循环等待 (对齐发版 acquirePermits).
     */
    void acquirePermits(RestartItem row, RestartRunContext ctx) throws InterruptedException {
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
    private void releasePermits(RestartItem row, RestartRunContext ctx) {
        globalPermits.release();
        Semaphore hostPermit = ctx.hostPermits.get(row.getHostId());
        if (hostPermit != null) {
            hostPermit.release();
        }
    }

    /** 等行集全部终态 (1s 心跳); 任务级超时 → 未终态行标 TIMEOUT + 尽力中断在途行. */
    private void waitForRows(RestartRunContext ctx, List<CompletableFuture<Void>> futures) {
        if (futures.isEmpty()) {
            return;
        }
        CompletableFuture<Void> all = CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
        while (true) {
            try {
                all.get(1, TimeUnit.SECONDS);
                return;
            } catch (ExecutionException ee) {
                log.error("[restart] 行 future 意外完成异常: restartId={}", ctx.restartId, ee);
                return;
            } catch (TimeoutException te) {
                if (Instant.now().isAfter(ctx.deadline)) {
                    log.error("[restart] 重启单级超时: restartId={}, 在途行 {} 个", ctx.restartId, futures.size());
                    for (CompletableFuture<Void> f : futures) {
                        f.cancel(true);
                    }
                    markNonTerminalRows(ctx.restartId, false, "重启单超时, 未执行完成");
                    return;
                }
                // 1s 心跳继续等 (取消由 cancel() 翻 ctx.cancelled, 行内自查退出)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ctx.cancelled = true;
                for (CompletableFuture<Void> f : futures) {
                    f.cancel(true);
                }
                markNonTerminalRows(ctx.restartId, true, null);
                return;
            }
        }
    }

    // ============== cancel ==============

    /**
     * 三层取消: ① CAS task cancel (RUNNING → CANCELLED) → ② ctx.cancelled +
     * interrupt 在途行 → ③ cancelPendingRows + 未跑批整批 SKIPPED.
     */
    public void cancel(String restartId) {
        if (taskMapper.cancel(restartId, Instant.now()) == 0) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE,
                    "重启单不在可取消状态 (仅执行中的重启单可以取消)");
        }
        RestartRunContext ctx = activeRuns.get(restartId);
        if (ctx != null) {
            ctx.cancelled = true;
            for (java.util.concurrent.Future<?> f : ctx.inflight) {
                f.cancel(true);
            }
        }
        // ctx == null = 单还在 DRAFT (无协调者): 行在此统一收口
        itemMapper.cancelPendingRows(restartId);
        skipRemainingBatches(batchMapper.selectByRestartId(restartId));
        log.info("[restart] 重启单已取消: restartId={}", restartId);
    }

    // ============== 汇总 ==============

    /** 单终态判定: 取消优先 (哪怕部分行已成功); 全跳过 = SUCCESS. (镜像发版 deriveFinalStatus) */
    static RestartTaskStatus deriveFinalStatus(boolean cancelled, int success, int failed, int skipped) {
        if (cancelled) {
            return RestartTaskStatus.CANCELLED;
        }
        if (failed == 0) {
            return RestartTaskStatus.SUCCESS;
        }
        if (success == 0 && skipped == 0) {
            return RestartTaskStatus.FAILED;
        }
        return RestartTaskStatus.PARTIAL;
    }

    private void summarize(String restartId, RestartRunContext ctx, boolean cancelled, Instant start) {
        // 兜底: 任何因竞态/打断留在非终态的行在此收口
        markNonTerminalRows(restartId, cancelled, cancelled ? null : "重启单已结束, 该行未执行");

        List<RestartItem> rows = itemMapper.selectByRestartId(restartId);
        Map<RestartItemStatus, Long> counts = rows.stream()
                .collect(Collectors.groupingBy(RestartItem::getStatus, Collectors.counting()));
        int success = counts.getOrDefault(RestartItemStatus.SUCCESS, 0L).intValue();
        int failed = counts.getOrDefault(RestartItemStatus.FAILED, 0L).intValue();
        int skipped = counts.getOrDefault(RestartItemStatus.SKIPPED, 0L).intValue();
        int cancelledCount = counts.getOrDefault(RestartItemStatus.CANCELLED, 0L).intValue();

        RestartTaskStatus status = deriveFinalStatus(cancelled || ctx.cancelled, success, failed, skipped);
        long durationMs = Duration.between(start, Instant.now()).toMillis();
        taskMapper.markFinished(restartId, status, success, failed, skipped, cancelledCount,
                null, Instant.now(), durationMs);
        log.info("[restart] 重启单完成: restartId={}, status={}, success={}, failed={}, skipped={}, cancelled={}, elapsedMs={}",
                restartId, status, success, failed, skipped, cancelledCount, durationMs);
    }

    /** 取消后未跑批整批 SKIPPED (非 PENDING 批不碰 — RUNNING 批由行收尾) */
    private void skipRemainingBatches(List<RestartBatch> batches) {
        for (RestartBatch batch : batches) {
            if (batch.getStatus() == RestartBatchStatus.PENDING) {
                batch.setStatus(RestartBatchStatus.SKIPPED);
                batch.setFinishedAt(Instant.now());
                batchMapper.updateById(batch);
            }
        }
    }

    private void markNonTerminalRows(String restartId, boolean asCancelled, String message) {
        for (RestartItem row : itemMapper.selectByRestartId(restartId)) {
            if (row.getStatus() == RestartItemStatus.PENDING || row.getStatus() == RestartItemStatus.RUNNING) {
                row.setStatus(asCancelled ? RestartItemStatus.CANCELLED : RestartItemStatus.FAILED);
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
     * 重启行无传输 (size 恒 null — 行预算只含停止/启动/验证段).
     */
    private Duration taskBudgetFor(List<RestartItem> rows, long extraIntervalMs, RestartTask task) {
        List<Long> rowSizes = rows.stream()
                .map(r -> (Long) null)
                .toList();
        Duration base = ReleaseTimeBudget.taskBudget(properties.getRelease(), properties.getProcess(),
                rowSizes, task == null ? null : task.getStopObserveSeconds());
        return extraIntervalMs > 0
                ? base.plusMillis(extraIntervalMs * 1000L) : base;
    }
}
