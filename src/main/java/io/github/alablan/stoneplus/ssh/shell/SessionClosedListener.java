package io.github.alablan.stoneplus.ssh.shell;

/**
 * 会话关闭回调 — Observer.
 * <p>
 * 无论何种原因结束 (用户关闭 / 远端退出 / 超时回收 / 建连失败) 都会且仅会回调一次,
 * 由 {@link ShellSession} 的状态机 CAS 保证 — 这是审计落库能拿到完整闭环的关键.
 *
 * @author Yanglf
 */
@FunctionalInterface
public interface SessionClosedListener {

    /**
     * @param reason     结束原因
     * @param durationMs 会话存活时长 (毫秒); 建连失败时为 0
     */
    void onClosed(CloseReason reason, long durationMs);
}
