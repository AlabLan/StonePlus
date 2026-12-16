package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.shell.CloseReason;
import io.github.alablan.stoneplus.ssh.shell.ShellSession;
import io.github.alablan.stoneplus.ssh.shell.ShellSessionFactory;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shell 会话管理器 — Registry + Facade.
 * <p>
 * 终端会话的<b>唯一登记处</b>: 并发配额、生命周期事件分发、空闲回收、停机收尾
 * 全部在这里收口, WebSocket Handler 只做协议适配, 不自己管理会话集合.
 *
 * <h2>并发配额</h2>
 * <p>
 * 全局上限用 {@link Semaphore} (与 {@code SshTaskPipeline} 的 sshPermits 同套路),
 * 单用户上限按登记表计数. permit 释放走 {@link AtomicBoolean} CAS —
 * 因为"建连失败"与"会话正常结束"都可能触发释放, 而
 * {@code MinaShellSession.close()} 只保证 listener 回调一次,
 * <b>不保证</b> build 中途抛异常时也走 listener, 两条路径必须各自幂等.
 *
 * <h2>Listener 分发</h2>
 * <p>
 * 审计等 {@link ShellSessionListener} 实现由 Spring 注入, 逐个回调且异常隔离 —
 * 单个 Listener 挂掉不得影响会话本身与其他 Listener (与 Pipeline 对
 * {@code ResultHandler} 的处理一致).
 *
 * @author Yanglf
 */
@Slf4j
@Component
// terminal 开关 (依赖链: ShellSessionFactory → SshClient; SshClient 单例见 config/SshClientConfig),
// enabled=false 时连同 Handler 一起不创建
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class ShellSessionManager implements DisposableBean {

    private final ShellSessionFactory sessionFactory;
    private final StonePlusProperties properties;
    private final List<ShellSessionListener> listeners;

    /** 登记表 — 会话登记 (含建连中的); 由 onClosed 统一摘除, 无僵尸路径 */
    private final Map<String, ManagedSession> sessions = new ConcurrentHashMap<>();
    /** 全局并发配额 — 释放时机有两处 (建连失败 / 会话结束), 用 CAS 防双释 */
    private final Semaphore permits;

    public ShellSessionManager(ShellSessionFactory sessionFactory,
                               StonePlusProperties properties,
                               List<ShellSessionListener> listeners) {
        this.sessionFactory = sessionFactory;
        this.properties = properties;
        this.listeners = listeners != null ? List.copyOf(listeners) : List.of();
        this.permits = new Semaphore(properties.getTerminal().getLimits().getMaxSessions());
        log.info("[terminal] 会话管理器初始化: 全局上限={}, 审计监听器={}",
                properties.getTerminal().getLimits().getMaxSessions(), this.listeners.size());
    }

    // ============== 生命周期 ==============

    /**
     * 建立并登记一个终端会话.
     * <p>
     * <b>阻塞方法</b> (内含 SSH 建连, 最长 {@code connect-timeout}): 调用方
     * (WebSocket Handler) 必须在 {@code shellExecutor} 上异步执行, 不得直接在
     * WS 握手线程调用.
     *
     * @throws BusinessException 配额已满 / 功能未启用
     */
    public ManagedSession open(OpenRequest request) {
        StonePlusProperties.Terminal cfg = properties.getTerminal();
        if (!cfg.isEnabled()) {
            throw new BusinessException("终端功能未启用");
        }
        StonePlusProperties.Terminal.Limits limits = cfg.getLimits();

        if (!permits.tryAcquire()) {
            // 提示语不区分"满员"细节, 避免给探测者容量情报
            throw new BusinessException("终端会话数已达上限, 请稍后重试");
        }
        AtomicBoolean permitReleased = new AtomicBoolean(false);
        try {
            long mine = sessions.values().stream()
                    .filter(s -> s.getUser().userId().equals(request.user().userId()))
                    .count();
            if (mine >= limits.getMaxSessionsPerUser()) {
                throw new BusinessException("您的终端会话数已达上限 ("
                        + limits.getMaxSessionsPerUser() + "), 请先关闭闲置会话");
            }

            String sessionId = IdWorker.getIdStr();
            HostIdentity identity =
                    new HostIdentity(request.hostIp(), request.sshUsername(), request.sshPort());
            ShellSession shell = sessionFactory.create(sessionId, identity);
            ManagedSession managed = new ManagedSession(sessionId, shell, request);

            // 会话结束 (任何原因) 的统一收尾: 摘除登记 + 释放配额 + 分发给审计.
            // 必须在 sessions.put 之前注册 — 保证"条目一旦可见, 清理路径就已存在".
            shell.onClosed((reason, durationMs) -> {
                sessions.remove(sessionId);
                releasePermit(permitReleased);
                dispatchClosed(managed, reason, durationMs);
            });

            // 先登记后 start: 若 start() 成功但远端 shell 立即退出 (受限账号
            // /bin/false 等), channel close future 会异步触发 close(REMOTE_EOF)
            // → onClosed → sessions.remove. 若把 put 放在 start() 之后, 这个 remove
            // 会在 put 之前空跑, 随后 put 把已关闭的会话重新登记成僵尸条目
            // (永久占配额, reaper 也收不掉 — close 幂等不重复回调).
            sessions.put(sessionId, managed);

            shell.start();

            // start() 期间会话可能已被并发 close (远端秒退 / 停机回收 / reaper):
            // onClosed 已摘除登记并释放配额, 这里只中断"已建立"流程,
            // 让调用方感知并给出明确提示, 不再继续 dispatchOpened
            if (!shell.state().isActive()) {
                throw new BusinessException("终端会话未能建立, 请重试");
            }
            dispatchOpened(managed);
            log.info("[terminal] 会话已建立: id={} user={} target={} client={}",
                    sessionId, request.user().username(), identity, request.clientIp());
            return managed;
        } catch (RuntimeException e) {
            // create()/start() 抛异常的路径: MinaShellSession.start 内部失败时会回调
            // onClosed (上面的收尾逻辑), 但 create() 在建连前的失败 (如取不到密码)
            // 走不到 listener — 这里兜底 CAS 释放, 保证 permit 永不泄漏
            releasePermit(permitReleased);
            throw e;
        }
    }

    /** 按 id 取已登记会话 (可能仍在建连中); 不存在返回 null */
    public ManagedSession get(String sessionId) {
        return sessions.get(sessionId);
    }

    /** 当前登记会话数 (含建连中的; 运维/监控用) */
    public int activeCount() {
        return sessions.size();
    }

    // ============== 命令分发 (入站管道的终点) ==============

    /**
     * 入站管道产出一条完整命令后调用 — 分发给审计等 Listener.
     * 由 WebSocket Handler 的命令提取管道调用, 不对会话数据流产生任何影响.
     */
    public void fireCommand(ManagedSession session, String command, boolean redacted) {
        long count = session.incrementCommandCount();
        long elapsed = System.currentTimeMillis() - session.getStartedAtMillis();
        for (ShellSessionListener listener : listeners) {
            try {
                listener.onCommand(session, command, redacted, elapsed);
            } catch (Exception e) {
                log.warn("[terminal] onCommand 监听器异常 ({}): {}",
                        listener.getClass().getSimpleName(), e.toString());
            }
        }
    }

    // ============== 空闲回收 ==============

    /**
     * 定时回收 — 空闲超时 / 超长存活.
     * <p>
     * 用户直接关掉浏览器 tab 时不会给服务端任何信号 (WS 断开能感知,
     * 但网络闪断后的"僵尸"感知不到), idle reaper 是最后一道兜底.
     */
    @Scheduled(fixedDelayString = "${stone-plus.terminal.reap-interval-ms:60000}")
    public void reapExpiredSessions() {
        if (sessions.isEmpty()) {
            return;
        }
        long idleLimit = properties.getTerminal().getLimits().getIdleTimeout().toMillis();
        long lifeLimit = properties.getTerminal().getLimits().getMaxLifetime().toMillis();
        for (ManagedSession ms : sessions.values()) {
            try {
                if (ms.idleMillis() >= idleLimit) {
                    log.info("[terminal] 回收空闲会话 {}: 空闲 {}ms",
                            ms.getSessionId(), ms.idleMillis());
                    ms.getShell().close(CloseReason.IDLE_TIMEOUT);
                } else if (ms.ageMillis() >= lifeLimit) {
                    log.info("[terminal] 回收超长会话 {}: 存活 {}ms",
                            ms.getSessionId(), ms.ageMillis());
                    ms.getShell().close(CloseReason.MAX_LIFETIME);
                }
            } catch (Exception e) {
                log.warn("[terminal] 回收会话 {} 异常: {}", ms.getSessionId(), e.toString());
            }
        }
    }

    // ============== 停机收尾 ==============

    /**
     * 容器关闭时回收全部会话 — {@code SERVER_SHUTDOWN} 会让审计记录
     * 与"用户主动关闭"区分开, 排障时能看出是发布导致的全员掉线.
     */
    @Override
    public void destroy() {
        if (sessions.isEmpty()) {
            return;
        }
        log.info("[terminal] 应用关闭, 回收活跃会话: {} 个", sessions.size());
        for (ManagedSession ms : sessions.values()) {
            try {
                ms.getShell().close(CloseReason.SERVER_SHUTDOWN);
            } catch (Exception e) {
                log.debug("[terminal] 停机回收会话 {} 异常 (忽略): {}",
                        ms.getSessionId(), e.toString());
            }
        }
    }

    // ============== 内部 ==============

    private void releasePermit(AtomicBoolean released) {
        if (released.compareAndSet(false, true)) {
            permits.release();
        }
    }

    private void dispatchOpened(ManagedSession session) {
        for (ShellSessionListener listener : listeners) {
            try {
                listener.onOpened(session);
            } catch (Exception e) {
                log.warn("[terminal] onOpened 监听器异常 ({}): {}",
                        listener.getClass().getSimpleName(), e.toString());
            }
        }
    }

    private void dispatchClosed(ManagedSession session, CloseReason reason, long durationMs) {
        for (ShellSessionListener listener : listeners) {
            try {
                listener.onClosed(session, reason, durationMs, session.getCommandCount().get());
            } catch (Exception e) {
                log.warn("[terminal] onClosed 监听器异常 ({}): {}",
                        listener.getClass().getSimpleName(), e.toString());
            }
        }
    }
}
