package io.github.alablan.stoneplus.ssh.shell;

import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshException;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.channel.ChannelShell;
import org.apache.sshd.client.session.ClientSession;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 基于 Apache MINA SSHD 的 {@link ShellSession} 实现.
 * <p>
 * 选 MINA 而非 JSch 的理由 (针对交互式场景, 非泛泛而谈):
 * <ul>
 *     <li><b>PTY 是一等公民</b> — {@code setPtyType / setPtyColumns / setPtyLines} 在
 *         {@code open()} 前声明即可; 窗口变化有专门的 {@code sendWindowChange},
 *         而 JSch 的 {@code setPtySize} 必须在 {@code connect()} 之后调用且行为微妙.</li>
 *     <li><b>信号支持</b> — 后续要做 Ctrl+C / SIGTERM 语义化, MINA 有
 *         {@code sendSignal(UnixSignal)}, JSch 没有对应 API.</li>
 *     <li><b>算法现代</b> — 不必像 {@code JschSshConnection.defaultConfig()} 那样为
 *         OpenSSH 7+ 手写 kex 白名单补丁.</li>
 *     <li><b>免读线程</b> — 通过 {@code channel.setOut(OutputStream)} 让 MINA 的 IO 线程
 *         把远端数据泵进回调, 无需为每个会话自建 {@code while(read())} 阻塞读线程.</li>
 * </ul>
 *
 * <h2>资源所有权</h2>
 * <ul>
 *     <li><b>拥有</b> {@code ClientSession} 与 {@code ChannelShell} — {@link #close} 时释放.</li>
 *     <li><b>不拥有</b> {@code SshClient} — 那是进程级单例 (含 NIO 线程池), 由
 *         {@link ShellSessionFactory} 持有并在容器销毁时统一 stop. 此处关闭它会波及所有会话.</li>
 * </ul>
 *
 * <h2>并发安全</h2>
 * <p>
 * 状态迁移全部走 {@link AtomicReference} CAS: WebSocket 关闭与 idle reaper 可能并发调
 * {@link #close}, 必须保证资源只释放一次、{@link SessionClosedListener} 只回调一次 —
 * 否则审计表会出现重复或缺失的结束记录.
 *
 * @author Yanglf
 */
@Slf4j
public class MinaShellSession implements ShellSession {

    private final String id;
    private final HostIdentity identity;
    private final ClientSession clientSession;
    private final PtyConfig ptyConfig;
    private final Duration connectTimeout;

    private final AtomicReference<ShellState> state = new AtomicReference<>(ShellState.NEW);
    private final List<OutputSink> outputSinks = new CopyOnWriteArrayList<>();
    private final List<SessionClosedListener> closedListeners = new CopyOnWriteArrayList<>();

    private volatile ChannelShell channel;
    /** 写入此流即发往远端 stdin ({@code ChannelSession#getInvertedIn}) */
    private volatile OutputStream remoteInput;
    private volatile Instant startedAt;

    /** resize 缓存 — 浏览器常在 ACTIVE 之前就上报窗口尺寸 */
    private final Object resizeLock = new Object();
    private int pendingColumns;
    private int pendingLines;

    /**
     * @param id             会话标识 (通常与审计表主键同源)
     * @param clientSession  已完成认证的会话; 本对象接管其生命周期
     * @param identity       目标主机账号
     * @param ptyConfig      PTY 参数
     * @param connectTimeout 打开 shell 通道的超时时间
     */
    public MinaShellSession(String id,
                            ClientSession clientSession,
                            HostIdentity identity,
                            PtyConfig ptyConfig,
                            Duration connectTimeout) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.clientSession = Objects.requireNonNull(clientSession, "clientSession must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
        this.ptyConfig = ptyConfig != null ? ptyConfig : PtyConfig.defaults();
        this.connectTimeout = connectTimeout != null ? connectTimeout : Duration.ofSeconds(15);
    }

    // ============== 元信息 ==============

    @Override
    public String id() {
        return id;
    }

    @Override
    public HostIdentity identity() {
        return identity;
    }

    @Override
    public ShellState state() {
        return state.get();
    }

    @Override
    public Instant startedAt() {
        return startedAt;
    }

    // ============== 生命周期 ==============

    @Override
    public void start() {
        if (!state.compareAndSet(ShellState.NEW, ShellState.CONNECTING)) {
            throw new IllegalStateException("会话状态非 NEW, 无法启动: id=" + id + " state=" + state.get());
        }
        startedAt = Instant.now();
        ChannelShell opened = null;
        try {
            ChannelShell ch = clientSession.createShellChannel();
            // 必须显式开启: createShellChannel() 无参重载不保证申请 PTY, 没有 PTY 的后果是
            // 终端无回显、vim/top 直接退化甚至报错. 这是实测最容易漏的一步.
            ch.setUsePty(true);
            // PTY 参数必须在 open() 之前声明 — MINA 会把它们打包进 pty-req 请求
            ch.setPtyType(ptyConfig.term());
            ch.setPtyColumns(ptyConfig.columns());
            ch.setPtyLines(ptyConfig.lines());
            // 让 MINA 的 IO 线程把远端数据泵进回调, 从而免掉自建读线程.
            // stderr 也必须设置: 不设则 MINA 默认写到 System.err, 污染服务端日志.
            ch.setOut(pumpStream);
            ch.setErr(pumpStream);
            ch.open().verify(connectTimeout);
            opened = ch;

            this.channel = ch;
            this.remoteInput = ch.getInvertedIn();

            // 远端 shell 退出 (exit / Ctrl+D) 时自动收尾, 保证审计闭环
            ch.addCloseFutureListener(future -> {
                if (state.get() == ShellState.ACTIVE) {
                    log.info("[shell:{}] 远端通道关闭, 按 REMOTE_EOF 收尾", id);
                    close(CloseReason.REMOTE_EOF);
                }
            });

            applyPendingResize(ch);

            // 建连期间可能已被 close (如 idle reaper 或用户秒关), 此时不应伪装成功
            if (!state.compareAndSet(ShellState.CONNECTING, ShellState.ACTIVE)) {
                throw new SshException("会话在建立过程中被关闭: " + identity);
            }
            log.info("[shell:{}] 会话已建立: {} term={} 窗口={}x{}",
                    id, identity, ptyConfig.term(), ptyConfig.columns(), ptyConfig.lines());
        } catch (Exception e) {
            // 建连失败也要走完整收尾: 释放半开资源 -> 终态 -> 回调 CONNECT_FAILED.
            // 否则审计表会留下一条永远没有结束时间的"幽灵会话".
            if (opened != null) {
                quietlyCloseChannel(opened);
            }
            if (state.compareAndSet(ShellState.CONNECTING, ShellState.CLOSING)) {
                releaseResources();
                state.set(ShellState.CLOSED);
                notifyClosed(CloseReason.CONNECT_FAILED);
            }
            throw (e instanceof SshException se) ? se
                    : new SshException("Shell 会话建立失败: " + identity, e);
        }
    }

    // ============== 入站 ==============

    @Override
    public void write(byte[] data, int offset, int length) {
        Objects.requireNonNull(data, "data must not be null");
        if (state.get() != ShellState.ACTIVE) {
            throw new IllegalStateException("会话未就绪, 拒绝写入: id=" + id + " state=" + state.get());
        }
        OutputStream in = remoteInput;
        if (in == null) {
            throw new IllegalStateException("远端输入流未就绪: id=" + id);
        }
        try {
            in.write(data, offset, length);
            // 必须 flush: ChannelSession 的 invertedIn 有缓冲, 不 flush 字符会卡在本地,
            // 表现是"敲了命令没反应", 极难排查
            in.flush();
        } catch (IOException e) {
            throw new SshException("写入远端失败: " + identity, e);
        }
    }

    @Override
    public void resize(int columns, int lines) {
        if (columns <= 0 || lines <= 0) {
            return;
        }
        synchronized (resizeLock) {
            pendingColumns = columns;
            pendingLines = lines;
        }
        ChannelShell ch = channel;
        if (state.get() == ShellState.ACTIVE && ch != null && ch.isOpen()) {
            applyWindowChange(ch, columns, lines);
        }
        // 非 ACTIVE: 仅缓存, 由 start() 末尾的 applyPendingResize 补发
    }

    private void applyPendingResize(ChannelShell ch) {
        int cols;
        int lines;
        synchronized (resizeLock) {
            cols = pendingColumns;
            lines = pendingLines;
        }
        if (cols > 0 && lines > 0) {
            applyWindowChange(ch, cols, lines);
        }
    }

    private void applyWindowChange(ChannelShell ch, int columns, int lines) {
        try {
            ch.sendWindowChange(columns, lines, 0, 0);
        } catch (Exception e) {
            // resize 失败不致命 (最多是显示错位), 不该因此杀掉整个会话
            log.warn("[shell:{}] 窗口大小变更失败 ({}x{}): {}", id, columns, lines, e.toString());
        }
    }

    // ============== 订阅 ==============

    @Override
    public void onOutput(OutputSink sink) {
        outputSinks.add(Objects.requireNonNull(sink, "sink must not be null"));
    }

    @Override
    public void onClosed(SessionClosedListener listener) {
        closedListeners.add(Objects.requireNonNull(listener, "listener must not be null"));
    }

    // ============== 出站 ==============

    /**
     * 远端数据泵 — 交给 MINA IO 线程回调.
     * <p>
     * 刻意不捕获后再抛: 单个 sink 异常不得影响其他 sink, 更不得冒泡到 MINA 的 IO 线程
     * (那会连带打挂整个 SshClient). 背压导致的发送失败由上层 {@code BackpressurePolicy}
     * 通过 {@link #close} 处理.
     */
    private final OutputStream pumpStream = new OutputStream() {
        @Override
        public void write(int b) {
            // 单字节路径几乎不会走到 (MINA 按块写), 但 OutputStream 要求实现
            dispatchOutput(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            dispatchOutput(b, off, len);
        }
    };

    private void dispatchOutput(byte[] chunk, int offset, int length) {
        if (length <= 0 || state.get() != ShellState.ACTIVE) {
            return;
        }
        for (OutputSink sink : outputSinks) {
            try {
                sink.accept(chunk, offset, length);
            } catch (Exception e) {
                log.warn("[shell:{}] 出站消费者异常, 已隔离: {}", id, e.toString());
            }
        }
    }

    // ============== 关闭 ==============

    @Override
    public void close(CloseReason reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        // CAS 抢占: 任意非终态 -> CLOSING, 只有一个线程能成功, 其余直接返回 (幂等)
        while (true) {
            ShellState cur = state.get();
            if (cur == ShellState.CLOSING || cur == ShellState.CLOSED) {
                log.debug("[shell:{}] 会话已在关闭流程中, 忽略重复 close({})", id, reason);
                return;
            }
            if (state.compareAndSet(cur, ShellState.CLOSING)) {
                break;
            }
        }
        try {
            releaseResources();
        } finally {
            state.set(ShellState.CLOSED);
            log.info("[shell:{}] 会话已关闭: reason={} duration={}ms",
                    id, reason, durationMillis());
            notifyClosed(reason);
        }
    }

    private void releaseResources() {
        ChannelShell ch = channel;
        if (ch != null) {
            quietlyCloseChannel(ch);
            channel = null;
        }
        remoteInput = null;
        try {
            if (clientSession.isOpen()) {
                // 本对象拥有 session 生命周期; SshClient 由 factory 持有, 此处绝不 stop
                clientSession.close(false);
            }
        } catch (Exception e) {
            log.debug("[shell:{}] 关闭 ClientSession 异常 (忽略): {}", id, e.toString());
        }
    }

    private void quietlyCloseChannel(ChannelShell ch) {
        try {
            if (ch.isOpen()) {
                ch.close(false);
            }
        } catch (Exception e) {
            log.debug("[shell:{}] 关闭 ChannelSession 异常 (忽略): {}", id, e.toString());
        }
    }

    private void notifyClosed(CloseReason reason) {
        long duration = durationMillis();
        for (SessionClosedListener listener : closedListeners) {
            try {
                listener.onClosed(reason, duration);
            } catch (Exception e) {
                // 审计落库失败不该影响会话关闭流程
                log.warn("[shell:{}] 关闭回调异常, 已隔离: {}", id, e.toString());
            }
        }
    }

    private long durationMillis() {
        Instant start = startedAt;
        return (start == null) ? 0L : Duration.between(start, Instant.now()).toMillis();
    }
}
