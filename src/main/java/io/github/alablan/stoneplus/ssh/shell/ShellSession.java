package io.github.alablan.stoneplus.ssh.shell;

import io.github.alablan.stoneplus.ssh.core.HostIdentity;

import java.io.Closeable;
import java.time.Instant;

/**
 * 交互式 Shell 会话 — 双向字节流语义.
 * <p>
 * 设计模式: Adapter — {@code MinaShellSession} 屏蔽 Apache MINA SSHD 的 API 细节,
 * 调用方 (WebSocket 层) 只面向本接口编程.
 *
 * <h2>为什么不是 {@code SshConnection}</h2>
 * <p>
 * {@code ssh.core.SshConnection} 是<b>请求-响应</b>语义: {@code exec()} 阻塞到命令结束,
 * 返回 {@code CommandResult(exitCode, stdout, stderr)}. 本接口是<b>双向字节流</b>语义:
 * 写入即发往远端 stdin, 远端输出通过 {@link OutputSink} 异步回调, 没有"结束"概念.
 * <p>
 * 若强行让本接口 {@code extends SshConnection}, 则 {@code upload / download / listDir /
 * localForward} 等十余个方法必须抛 {@code UnsupportedOperationException} —
 * 典型的<b>里氏替换原则违反</b>与接口污染. 因此本包与 {@code ssh.core} <b>平级且互不依赖</b>,
 * 仅共用 {@link HostIdentity} / {@code SshException} / {@code CredentialProvider} 这几个
 * 与语义无关的基础设施. 这是<b>接口隔离原则</b>的典型应用.
 *
 * <h2>线程模型</h2>
 * <ul>
 *     <li>出站: 由 SSH 框架的 IO 线程泵送, 实现方<b>不应</b>为每个会话额外创建读线程.
 *         {@code OutputSink} 在框架 IO 线程上被回调, 因此实现必须快速返回.</li>
 *     <li>入站: {@link #write} 可被任意线程调用, 实现方需保证线程安全.</li>
 *     <li>关闭: {@link #close} 必须幂等 — WebSocket 关闭与 idle reaper 可能并发触发.</li>
 * </ul>
 *
 * <h2>包约束</h2>
 * <p>与 {@code ssh.core} 一致: 本包禁止依赖任何业务包 ({@code host.*} / {@code user.*} 等).
 * 授权、审计等需要访问业务数据的能力, 一律由上层 {@code terminal} 包通过
 * {@link OutputSink} / {@link SessionClosedListener} 这两个回调注入.
 *
 * @author Yanglf
 */
public interface ShellSession extends Closeable {

    /** 会话唯一标识 — 与审计表 {@code terminal_session.id} 同源 */
    String id();

    /** 目标主机账号 */
    HostIdentity identity();

    /** 当前状态 */
    ShellState state();

    /** 会话建立时刻; {@link ShellState#NEW} 状态下为 null */
    Instant startedAt();

    // ============== 生命周期 ==============

    /**
     * 建立 SSH 连接、认证并申请 PTY.
     * <p>
     * 阻塞直到建连成功或失败. 失败时抛 {@code SshException} 并把状态迁移到
     * {@link ShellState#CLOSED}, 同时以 {@link CloseReason#CONNECT_FAILED} 回调
     * {@link SessionClosedListener} — 保证"建连失败"也能在审计里留下闭环记录.
     *
     * @throws io.github.alablan.stoneplus.ssh.core.SshException 建连 / 认证 / 申请 PTY 失败
     * @throws IllegalStateException                           会话状态非 {@link ShellState#NEW}
     */
    void start();

    // ============== 入站 (浏览器 → 主机) ==============

    /**
     * 写入远端 stdin.
     * <p>
     * <b>必须是原始字节</b>: UTF-8 是多字节编码, 一个中文字符的字节可能被拆在多次调用中,
     * 任何一处按字符处理都会产生乱码. 因此本接口不做任何字符解码.
     *
     * @param data   待写入数据
     * @param offset 起始下标
     * @param length 有效长度
     * @throws IllegalStateException 会话未处于 {@link ShellState#ACTIVE}
     */
    void write(byte[] data, int offset, int length);

    /** 写入整个数组 — 等价于 {@code write(data, 0, data.length)} */
    default void write(byte[] data) {
        write(data, 0, data.length);
    }

    /**
     * 通知远端窗口大小变化 (等价于 SIGWINCH).
     * <p>
     * 未 {@link #start()} 时调用不会报错, 而是<b>缓存</b>最新尺寸并在建连后应用 —
     * 浏览器常在连接建立完成前就上报尺寸.
     *
     * @param columns 列数
     * @param lines   行数
     */
    void resize(int columns, int lines);

    // ============== 出站 (主机 → 浏览器) ==============

    /**
     * 订阅出站数据 — 多次调用为<b>追加</b>而非覆盖, 支持多个消费者
     * (如 WebSocket 转发 + 会话录制) 互不干扰.
     *
     * @param sink 消费者, 不允许 null
     */
    void onOutput(OutputSink sink);

    /**
     * 订阅关闭事件 — 多次调用为<b>追加</b>. 保证有且仅有一次回调.
     *
     * @param listener 监听器, 不允许 null
     */
    void onClosed(SessionClosedListener listener);

    // ============== 关闭 ==============

    /**
     * 关闭会话并释放 SSH 资源. 幂等 — 重复调用无副作用, 后续调用忽略新原因.
     *
     * @param reason 结束原因, 会透传给 {@link SessionClosedListener}
     */
    void close(CloseReason reason);

    /**
     * {@inheritDoc}
     * <p>
     * 收窄为不抛受检异常, 并按 {@link CloseReason#CLIENT_CLOSE} 处理 —
     * 便于在 try-with-resources 中使用.
     */
    @Override
    default void close() {
        close(CloseReason.CLIENT_CLOSE);
    }
}
