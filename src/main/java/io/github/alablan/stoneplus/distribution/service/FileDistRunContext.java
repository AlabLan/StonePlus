package io.github.alablan.stoneplus.distribution.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;

/**
 * 一次任务执行的运行时上下文 — harness 与行 runner 之间共享的任务级状态.
 * <p>
 * 按源缓存 (§0.4): "一个源 → N 个目标"是最高频形态, md5 / 打包产物按源
 * 任务内只算/打一次, 其他行 join 同一个 future. 行在拿到准入许可前 park 在
 * harness 线程的信号量上 (DB 里仍是 PENDING), 不占本类任何资源.
 *
 * @author Yanglf
 */
public class FileDistRunContext {

    /** 远端源文件信息 (md5 + 大小) — key: hostId|accountId|path */
    record SourceInfo(String md5, long size) {
    }

    /** 远端目录打包产物 — 打包一次, 组内所有行共享产物路径与校验值 */
    record PackInfo(String tarPath, String md5, long size) {
    }

    /** 打包产物清理项 (任务终态时尽力删除远端临时 tar) */
    record PackCleanup(String ip, String user, String tarPath) {
    }

    final String taskId;
    /** 任务级截止时刻 (taskTimeout; 行级超时由各 runner 自行约束) */
    final Instant deadline;
    /** 本机目录打包管道限流 (防 20 路并行 tar 的本地 CPU/IO 尖峰) */
    final Semaphore localPackPermits;

    volatile boolean cancelled;

    final ConcurrentMap<String, CompletableFuture<SourceInfo>> sourceCache = new ConcurrentHashMap<>();
    final ConcurrentMap<String, CompletableFuture<PackInfo>> packCache = new ConcurrentHashMap<>();
    final Map<String, Semaphore> srcPermits = new ConcurrentHashMap<>();
    final List<CompletableFuture<?>> inflight = new CopyOnWriteArrayList<>();
    final List<PackCleanup> packCleanups = new CopyOnWriteArrayList<>();

    FileDistRunContext(String taskId, Instant deadline, Semaphore localPackPermits) {
        this.taskId = taskId;
        this.deadline = deadline;
        this.localPackPermits = localPackPermits;
    }

    static String sourceKey(String hostId, String accountId, String path) {
        return hostId + "|" + accountId + "|" + path;
    }

    static String packKey(String hostId, String accountId, String dir) {
        return hostId + "|" + accountId + "|" + dir;
    }
}
