package io.github.alablan.stoneplus.release.service;

import java.time.Instant;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * 一次发布单执行的共享上下文 (镜像 {@code FileDistRunContext} 的取消/在途结构) —
 * 执行 harness 创建、行执行器只读消费.
 * <p>
 * 取消模型 (三层之一): {@code cancel()} 端点翻 {@code cancelled} + interrupt 在途行,
 * 行内阶段边界自查 {@link #checkCancel()} 退出 — 与 file-dist 同款, MINA 阻塞等待的
 * 解套靠对端超时, 不做暴力 thread stop.
 *
 * @author Yanglf
 */
public class ReleaseRunContext {

    /** 发布单 id */
    public final String releaseId;
    /** 任务级 deadline (发布单级超时, 行在信号量排队不消耗行级超时但消耗本 deadline) */
    public final Instant deadline;
    /** 在途行 future 注册表 — 取消端点经此 interrupt */
    public final Queue<Future<?>> inflight = new ConcurrentLinkedQueue<>();
    /** 取消信号 (volatile: 行线程读, 取消端点写) */
    public volatile boolean cancelled;

    /** 每台主机的行数许可 (hostId → Semaphore(hostConcurrency), 防同机重启风暴) — harness 准入用 */
    final Map<String, Semaphore> hostPermits = new ConcurrentHashMap<>();
    /** 每台主机同时执行的行数 — 由 stone-plus.release.host-concurrency 注入 (默认 2) */
    private final int hostConcurrency;

    public ReleaseRunContext(String releaseId, Instant deadline, int hostConcurrency) {
        this.releaseId = releaseId;
        this.deadline = deadline;
        this.hostConcurrency = Math.max(1, hostConcurrency);
    }

    Semaphore hostPermit(String hostId) {
        return hostPermits.computeIfAbsent(hostId, k -> new Semaphore(hostConcurrency));
    }

    /** 行执行器在阶段边界调用 — 取消即抛出, 行状态由 runner 收尾写 CANCELLED */
    public void checkCancel() {
        if (cancelled) {
            throw new ReleaseRowSignals.RowCancelled();
        }
    }
}
