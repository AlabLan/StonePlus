package io.github.alablan.stoneplus.ssh.shell;

/**
 * Shell 会话状态.
 * <p>
 * 状态机:
 * <pre>
 *   NEW ──start()──> CONNECTING ──建连成功──> ACTIVE ──close()──> CLOSING ──> CLOSED
 *                        │                      │
 *                        └──建连失败──────────────┘
 * </pre>
 * <p>
 * <b>刻意不引入 State 模式</b>: 状态只有 5 个、转换规则简单 (且大部分是单向不可逆的),
 * 引入 State 模式会产生 5 个状态类 + 1 个 Context, 属于过度设计.
 * 并发安全由 {@code MinaShellSession} 内的 {@code AtomicReference<ShellState>} + CAS 承担 —
 * 因为 WebSocket 关闭与 idle reaper 可能同时触发 {@code close()}, 必须保证幂等.
 *
 * @author Yanglf
 */
public enum ShellState {

    /** 已创建, 尚未调用 start() */
    NEW,

    /** 正在建立 SSH 连接 / 认证 / 申请 PTY */
    CONNECTING,

    /** 会话可用, 双向字节流已打通 */
    ACTIVE,

    /** 正在关闭, 资源回收中 (SSH channel / session 尚未完全释放) */
    CLOSING,

    /** 已关闭, 终态, 所有资源已释放 */
    CLOSED;

    /** 是否终态 — 终态不可再迁移 */
    public boolean isTerminal() {
        return this == CLOSED;
    }

    /** 是否可收发数据 */
    public boolean isActive() {
        return this == ACTIVE;
    }
}
