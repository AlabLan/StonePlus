package io.github.alablan.stoneplus.ssh.shell;

/**
 * Shell 会话结束原因.
 * <p>
 * 直接落 {@code terminal_session.end_reason} 列, 审计排障时用来区分
 * "用户正常关页面" 与 "被系统策略杀掉" — 后者往往意味着需要关注 (会话泄漏 / 用户忘关 / 攻击探测).
 *
 * @author Yanglf
 */
public enum CloseReason {

    /** 用户主动关闭 (断开 WebSocket / 点关闭按钮) */
    CLIENT_CLOSE,

    /** 空闲超时被回收 (idle reaper) */
    IDLE_TIMEOUT,

    /** 超过最大存活时长被强制回收 */
    MAX_LIFETIME,

    /** 远端 shell 退出 (输入 exit / Ctrl+D, 或远端进程结束) */
    REMOTE_EOF,

    /** 建连失败 (网络不可达 / 认证失败 / PTY 申请失败) */
    CONNECT_FAILED,

    /** 传输过程 IO 异常 (连接被重置等) */
    IO_ERROR,

    /** 应用关闭 (Spring 容器销毁, @PreDestroy 统一回收) */
    SERVER_SHUTDOWN,

    /**
     * 硬崩溃遗留补记 (kill -9 / 断电 / OOM): 进程未执行 {@code @PreDestroy},
     * 由启动时 {@code TerminalSessionStartupCleaner} 把上次崩溃前未结束的
     * 会话批量补终态. 与 {@link #SERVER_SHUTDOWN} 区分开, 便于看出是"发布下线"
     * 还是"异常崩溃".
     */
    SERVER_CRASH,

    /**
     * 背压超限 — 出站数据堆积超过阈值 (如 cat 大文件), 为避免 OOM 主动断开.
     * <p>
     * 记为独立原因而非 IO_ERROR: 前者是系统自我保护 (可预期, 需调参),
     * 后者是网络层故障 (需排查基础设施).
     */
    BACKPRESSURE;

    /**
     * 是否异常结束 — 用于审计列表高亮.
     * <p>
     * {@link #CLIENT_CLOSE} 与 {@link #REMOTE_EOF} 属于用户主动的正常退出,
     * 其余均为系统介入或故障.
     */
    public boolean isAbnormal() {
        return this != CLIENT_CLOSE && this != REMOTE_EOF;
    }
}
