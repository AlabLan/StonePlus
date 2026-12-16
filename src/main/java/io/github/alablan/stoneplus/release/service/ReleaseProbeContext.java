package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 一次批量落位探测的共享上下文 (试算端点与创建冻结终解析共用 — 同一次解析同一份连接策略):
 * 同身份 (host,account) 合并一条 transport + 锁内串行 (SftpClient 非线程安全),
 * 结束后 {@link #closeAll()} 统一关连接 (一任务一连接红线: 用完即关, 不跨调用复用)。
 * <p>
 * 线程模型 (镜像 {@code FileDistPreflightService} 类注释 L51-54): 行级并发投 sshExecutor,
 * 同身份的行必须先 {@link #lockFor(HostIdentity)} 再 {@link #transportFor(HostIdentity)}
 * (懒建连防并发重复建连, 建完即被同锁使用)。
 *
 * @author Yanglf
 */
@Slf4j
final class ReleaseProbeContext {

    final Map<HostIdentity, RemoteFileTransport> transports = new ConcurrentHashMap<>();
    private final Map<HostIdentity, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final RemoteFileTransportFactory transportFactory;

    ReleaseProbeContext(RemoteFileTransportFactory transportFactory) {
        this.transportFactory = transportFactory;
    }

    ReentrantLock lockFor(HostIdentity identity) {
        return locks.computeIfAbsent(identity, key -> new ReentrantLock());
    }

    /** 必须持该身份锁调用 (懒建连防并发重复建连, 建完即被同锁使用) */
    RemoteFileTransport transportFor(HostIdentity identity) {
        RemoteFileTransport existing = transports.get(identity);
        if (existing != null) {
            return existing;
        }
        RemoteFileTransport created = transportFactory.open(identity);
        transports.put(identity, created);
        return created;
    }

    /** 探测结束统一关连接 (单条失败仅记日志 — 连接关闭不改变业务结论) */
    void closeAll() {
        for (RemoteFileTransport t : transports.values()) {
            try {
                t.close();
            } catch (Exception e) {
                log.debug("[release] 试算连接关闭异常 (忽略): {}", e.toString());
            }
        }
    }
}
