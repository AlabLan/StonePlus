package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.ssh.shell.CloseReason;

/**
 * Shell 会话事件监听器 — Observer.
 * <p>
 * 审计、告警、录像等横向能力全部通过实现本接口挂入, 会话主流程
 * ({@link ShellSessionManager} / {@code TerminalWebSocketHandler}) 对它们的存在
 * <b>完全无感知</b> — 将来新增"危险命令实时告警"或"会话录像", 只需新增实现类.
 * <p>
 * 三个回调都<b>禁止抛异常</b>: Manager 侧已做异常隔离, 但实现方仍应自行兜底,
 * 避免"审计失败影响终端可用性"这类主次颠倒.
 * <p>
 * 方法全部 {@code default} 空实现 — 与 {@code SshOperation.resultHandler()}
 * 返回 null 表示可选是同一设计口径, 实现方按需覆盖.
 *
 * @author Yanglf
 */
public interface ShellSessionListener {

    /** 会话建立成功 (SSH 连接 + PTY 就绪) */
    default void onOpened(ManagedSession session) {
    }

    /**
     * 会话内产生一条完整命令 (入站管道按行切出并脱敏后回调).
     *
     * @param session   所属会话
     * @param command   命令文本 (已脱敏)
     * @param redacted  true=疑似含密码已替换为 ******
     * @param elapsedMs 相对会话开始的偏移毫秒
     */
    default void onCommand(ManagedSession session, String command, boolean redacted, long elapsedMs) {
    }

    /**
     * 会话结束 (保证有且仅有一次回调, 建连失败也会以
     * {@link CloseReason#CONNECT_FAILED} 到达这里).
     *
     * @param commandCount 该会话累计命令条数
     */
    default void onClosed(ManagedSession session, CloseReason reason, long durationMs, long commandCount) {
    }
}
