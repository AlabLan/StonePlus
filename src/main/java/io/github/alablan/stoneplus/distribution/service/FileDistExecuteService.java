package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.enums.FileDistErrorCategory;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.distribution.support.FileDistTimeBudget;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 执行 harness (SPEC_FILE_DISTRIBUTION §1.2/§1.3/§4).
 * <p>
 * 职责: 任务认领后的行喂入 (双信号量准入) → 等全部行到终态 → 汇总 → 任务终态.
 * 自身<b>不碰传输</b>: 行在拿到许可前 park 在信号量上 (DB 里仍是 PENDING),
 * 任意多任务并发都不会触发线程池拒绝 — 行永远在 DB 里排队 (§1.2).
 * <p>
 * 反压自包含: worker poll 前看全局信号量剩余许可 (§1.3), 不碰共享 BackpressureDecider.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class FileDistExecuteService {

    private final FileDistTaskMapper taskMapper;
    private final FileDistItemMapper itemMapper;
    private final FileDistRowExecutor rowExecutor;
    private final RemoteFileTransportFactory transportFactory;
    private final StonePlusProperties properties;

    @Qualifier("distExecutor")
    private final ThreadPoolTaskExecutor distExecutor;

    @Qualifier("distLauncherExecutor")
    private final ThreadPoolTaskExecutor launcherExecutor;

    /** 全局传输许可 (跨任务共享) — 许可数 = distExecutor 线程数; 剩余许可 = worker 反压信号 */
    private final Semaphore globalPermits;
    /** 本机目录打包管道限流 */
    private final Semaphore localPackPermits;
    /** 在途任务注册表 — 取消端点经此通知 harness 与在途行 */
    private final Map<String, FileDistRunContext> activeRuns = new ConcurrentHashMap<>();

    public FileDistExecuteService(FileDistTaskMapper taskMapper, FileDistItemMapper itemMapper,
                                  FileDistRowExecutor rowExecutor, RemoteFileTransportFactory transportFactory,
                                  StonePlusProperties properties,
                                  @Qualifier("distExecutor") ThreadPoolTaskExecutor distExecutor,
                                  @Qualifier("distLauncherExecutor") ThreadPoolTaskExecutor launcherExecutor) {
        this.taskMapper = taskMapper;
        this.itemMapper = itemMapper;
        this.rowExecutor = rowExecutor;
        this.transportFactory = transportFactory;
        this.properties = properties;
        this.distExecutor = distExecutor;
        this.launcherExecutor = launcherExecutor;
        this.globalPermits = new Semaphore(properties.getFileDist().getThreadPoolSize());
        this.localPackPermits = new Semaphore(properties.getFileDist().getLocalPackConcurrency());
    }

    // ============== 提交 (Controller 调用) ==============

    /** DRAFT → PENDING (预检门槛 + 可执行行数门槛 + 跳过无效行确认). */
    public void submit(String taskId, boolean confirmSkip) {
        FileDistTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.FILE_DIST_TASK_NOT_FOUND);
        }
        if (task.getStatus() != FileDistTaskStatus.DRAFT) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE, "仅草稿任务可以提交执行");
        }
        if (task.getPreflightStatus() == FileDistPreflightStatus.NONE) {
            throw new BusinessException(ResultCode.FILE_DIST_PREFLIGHT_REQUIRED,
                    "请先在草稿页完成预检, 再提交执行");
        }
        // 可执行/无效行数读行表实时值, 不读任务表快照 — 预检会把 PENDING 行翻成 INVALID,
        // 快照 validCount 在预检后已过期 (IT 实证: 快照会让"跳过无效行"门槛放行 0 可执行行)
        List<FileDistItem> allRows = itemMapper.selectByTaskId(taskId);
        int valid = (int) allRows.stream().filter(r -> r.getStatus() == FileDistItemStatus.PENDING).count();
        int invalid = (int) allRows.stream().filter(r -> r.getStatus() == FileDistItemStatus.INVALID).count();
        if (valid == 0) {
            throw new BusinessException(ResultCode.FILE_DIST_NO_EXECUTABLE_ROW);
        }
        if (invalid > 0 && !confirmSkip) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "存在 " + invalid + " 行无效行; 确认将执行 " + valid + " 行并跳过这些无效行后重试");
        }
        if (taskMapper.submit(taskId) == 0) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE, "任务状态已变化, 请刷新后重试");
        }
        log.info("[file-dist] 任务已提交: taskId={}, valid={}, invalid={}", taskId, valid, invalid);
    }

    // ============== 执行 (Worker 调用) ==============

    /** worker 反压信号: 全局许可耗尽 → 本轮跳过 poll. */
    public boolean hasCapacity() {
        return globalPermits.availablePermits() > 0;
    }

    /** 认领并执行一个 PENDING 任务 (在 launcher 线程上协调, 直到任务终态). */
    public void run(String taskId) {
        FileDistTask task = taskMapper.selectById(taskId);
        if (task == null || task.getStatus() != FileDistTaskStatus.PENDING) {
            return;
        }
        // CAS claim: 抢不到说明被并发认领/已取消
        if (taskMapper.claimRunning(taskId, Instant.now()) == 0) {
            log.debug("[file-dist] 任务已被其他实例认领或已取消: {}", taskId);
            return;
        }
        FileDistTask fresh = taskMapper.selectById(taskId);
        if (fresh == null || fresh.getStatus() != FileDistTaskStatus.RUNNING) {
            return; // 认领后立刻被取消
        }

        // 任务级 deadline 先载行后计算 (2026-10-21 动态化): 行在信号量排队不消耗行级
        // 超时但消耗任务级 deadline, cap 必须按 "Σ 各行实际生效预算 ÷ 有效并行度 × 1.5"
        // 的形状算, 固定 taskTimeout 只是基本值 floor
        List<FileDistItem> rows = itemMapper.selectByTaskId(taskId);
        Instant start = Instant.now();
        Duration budget = FileDistTimeBudget.taskBudget(properties.getFileDist(), rows.stream()
                .filter(r -> r.getStatus() == FileDistItemStatus.PENDING)
                .map(FileDistItem::getSrcFileSize)
                .toList());
        FileDistRunContext ctx = new FileDistRunContext(taskId, start.plus(budget), localPackPermits);
        activeRuns.put(taskId, ctx);
        boolean cancelled = false;
        try {
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (FileDistItem row : rows) {
                if (row.getStatus() != FileDistItemStatus.PENDING) {
                    continue;
                }
                if (ctx.cancelled) {
                    cancelled = true;
                    break;
                }
                try {
                    acquirePermits(row, ctx);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelled = true;
                    break;
                }
                CompletableFuture<Void> f = CompletableFuture.runAsync(() -> rowExecutor.run(row, ctx), distExecutor);
                ctx.inflight.add(f);
                f.whenComplete((v, e) -> {
                    releasePermits(row, ctx);
                    ctx.inflight.remove(f);
                });
                futures.add(f);
            }
            waitForRows(ctx, futures);
        } finally {
            activeRuns.remove(taskId);
            summarize(taskId, ctx, cancelled, start);
        }
    }

    /**
     * 双信号量准入 — 顺序刻意"先源后全局": 等全局许可的行只占本源 1 个槽位,
     * 不阻塞同源其他行, 也无循环等待 (§1.2).
     */
    private void acquirePermits(FileDistItem row, FileDistRunContext ctx) throws InterruptedException {
        if (row.getSrcLocation() == FileDistSrcLocation.REMOTE && row.getSrcHostId() != null) {
            Semaphore srcPermit = ctx.srcPermits.computeIfAbsent(row.getSrcHostId(),
                    k -> new Semaphore(properties.getFileDist().getSourceHostConcurrency()));
            srcPermit.acquire();
            try {
                globalPermits.acquire();
            } catch (InterruptedException e) {
                srcPermit.release();
                throw e;
            }
        } else {
            // 本机源零连接零进程开销, 不占源主机许可 (§1.2), 仅受全局许可约束
            globalPermits.acquire();
        }
    }

    /** 逆序释放 (先全局后源 — 与获取顺序对称) */
    private void releasePermits(FileDistItem row, FileDistRunContext ctx) {
        globalPermits.release();
        if (row.getSrcLocation() == FileDistSrcLocation.REMOTE && row.getSrcHostId() != null) {
            Semaphore srcPermit = ctx.srcPermits.get(row.getSrcHostId());
            if (srcPermit != null) {
                srcPermit.release();
            }
        }
    }

    /** 等全部行到终态; 任务级超时 → 未终态行标 TIMEOUT + 尽力中断在途行. */
    private void waitForRows(FileDistRunContext ctx, List<CompletableFuture<Void>> futures) {
        CompletableFuture<Void> all = CompletableFuture.allOf(
                futures.toArray(new CompletableFuture[0]));
        while (true) {
            try {
                all.get(1, TimeUnit.SECONDS);
                return;
            } catch (ExecutionException ee) {
                // 行内异常已在 RowExecutor 内部消化成行终态; allOf 抛出说明 harness 外层逻辑有 bug
                log.error("[file-dist] 行 future 意外完成异常: taskId={}", ctx.taskId, ee);
                return;
            } catch (TimeoutException te) {
                if (Instant.now().isAfter(ctx.deadline)) {
                    log.error("[file-dist] 任务级超时: taskId={}, 在途行 {} 个", ctx.taskId, futures.size());
                    for (CompletableFuture<Void> f : futures) {
                        f.cancel(true); // interrupt 在途线程; MINA 阻塞的解套靠对端超时 (行注释见 RowExecutor)
                    }
                    markNonTerminalRows(ctx.taskId, false, "任务超时, 未执行完成");
                    return;
                }
                // 1s 心跳继续等 (取消由 cancel() 翻 ctx.cancelled, 行内自查退出)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ctx.cancelled = true;
                for (CompletableFuture<Void> f : futures) {
                    f.cancel(true);
                }
                markNonTerminalRows(ctx.taskId, true, null);
                return;
            }
        }
    }

    // ============== 取消 (Controller 调用) ==============

    /** PENDING/RUNNING → CANCELLED; DB 里排队的行翻 CANCELLED, 在途行由 runner 收尾. */
    public void cancel(String taskId) {
        if (taskMapper.cancel(taskId, Instant.now()) == 0) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE,
                    "任务不在可取消状态 (仅排队中/执行中的任务可以取消)");
        }
        FileDistRunContext ctx = activeRuns.get(taskId);
        if (ctx != null) {
            ctx.cancelled = true;
            for (CompletableFuture<?> f : ctx.inflight) {
                f.cancel(true);
            }
        }
        // ctx == null = 任务还在 PENDING (未被认领): worker 的 CAS claim 会失败, 行在此统一收口
        itemMapper.cancelPendingRows(taskId);
        log.info("[file-dist] 任务已取消: taskId={}", taskId);
    }

    // ============== 汇总 ==============

    private void summarize(String taskId, FileDistRunContext ctx, boolean cancelled, Instant start) {
        // 打包产物清理 (尽力) — 平台标记文件, 清不掉也只是残留可识别
        cleanupPackFiles(ctx);
        // 兜底: 任何因竞态留在非终态的行在此收口 (喂入被打断 / 崩溃恢复窗口)
        markNonTerminalRows(taskId, cancelled, cancelled ? null : "任务已结束, 该行未执行");

        List<FileDistItem> rows = itemMapper.selectByTaskId(taskId);
        Map<FileDistItemStatus, Long> counts = rows.stream()
                .collect(Collectors.groupingBy(FileDistItem::getStatus, Collectors.counting()));
        int success = counts.getOrDefault(FileDistItemStatus.SUCCESS, 0L).intValue();
        int failed = counts.getOrDefault(FileDistItemStatus.FAILED, 0L).intValue();
        int skipped = counts.getOrDefault(FileDistItemStatus.SKIPPED, 0L).intValue();
        int cancelledCount = counts.getOrDefault(FileDistItemStatus.CANCELLED, 0L).intValue();

        FileDistTaskStatus status = deriveFinalStatus(cancelled || ctx.cancelled, success, failed, skipped);
        long durationMs = Duration.between(start, Instant.now()).toMillis();
        taskMapper.markFinished(taskId, status, success, failed, skipped, cancelledCount,
                null, Instant.now(), durationMs);
        log.info("[file-dist] 任务完成: taskId={}, status={}, success={}, failed={}, skipped={}, cancelled={}, elapsedMs={}",
                taskId, status, success, failed, skipped, cancelledCount, durationMs);
    }

    /** 终态判定: 取消优先 (哪怕部分行已成功); 全跳过 = SUCCESS (没有任何行被失败) */
    static FileDistTaskStatus deriveFinalStatus(boolean cancelled, int success, int failed, int skipped) {
        if (cancelled) {
            return FileDistTaskStatus.CANCELLED;
        }
        if (failed == 0) {
            return FileDistTaskStatus.SUCCESS;
        }
        if (success == 0 && skipped == 0) {
            return FileDistTaskStatus.FAILED;
        }
        return FileDistTaskStatus.PARTIAL;
    }

    private void markNonTerminalRows(String taskId, boolean asCancelled, String message) {
        for (FileDistItem row : itemMapper.selectByTaskId(taskId)) {
            if (row.getStatus() == FileDistItemStatus.PENDING || row.getStatus() == FileDistItemStatus.RUNNING) {
                row.setStatus(asCancelled ? FileDistItemStatus.CANCELLED : FileDistItemStatus.FAILED);
                if (!asCancelled) {
                    row.setErrorCategory(FileDistErrorCategory.TIMEOUT);
                    row.setErrorMessage(message);
                }
                itemMapper.updateById(row);
            }
        }
    }

    /** 任务终态时尽力清理远端打包产物 (去重后逐源清理; 清不掉只是平台标记残留) */
    private void cleanupPackFiles(FileDistRunContext ctx) {
        ctx.packCleanups.stream().map(FileDistRunContext.PackCleanup::tarPath).distinct().forEach(tarPath -> {
            FileDistRunContext.PackCleanup c = ctx.packCleanups.stream()
                    .filter(p -> p.tarPath().equals(tarPath)).findFirst().orElse(null);
            if (c == null) {
                return;
            }
            try (RemoteFileTransport t = transportFactory.open(new HostIdentity(c.ip(), c.user()))) {
                t.exec("rm -f -- " + ShellQuote.quote(tarPath), properties.getFile().getProbeTimeout());
            } catch (Exception e) {
                log.warn("[file-dist] 打包产物清理失败 (残留可按平台标记识别): {}", tarPath);
            }
        });
    }
}
