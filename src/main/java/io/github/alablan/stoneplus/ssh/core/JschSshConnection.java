package io.github.alablan.stoneplus.ssh.core;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * 基于 JSch 的 {@link SshConnection} 实现 (命令执行路径).
 * <p>
 * 状态机:
 * <pre>
 *   NEW ──构造函数自动 connect()──> CONNECTED ──close()──> CLOSED
 * </pre>
 * <p>
 * 构造失败 (网络/auth) 抛 {@link SshException}, 不会留下半连接资源.
 * 连接要么建好, 要么抛错, 没有中间态 — 业务侧不需要显式调 {@code connect()}.
 * <p>
 * 批处理模式复用率低, 因此不为 SSH 连接维护池, 每次任务新建、用完即关.
 * <p>
 * 历史说明 (2026-09-24): 本类曾经还实现 SFTP / 端口转发 (接口死方法, 全仓零调用),
 * 已随 {@link SshConnection} 契约一并移除; 文件传输走 file 包的 RemoteFileTransport.
 *
 * @author Yanglf
 */
@Slf4j
public class JschSshConnection implements SshConnection {

    private static final JSch JSCH = new JSch();

    /**
     * SSH 建连超时 (ms), 来自 {@code stone-plus.ssh.connect-timeout} 配置.
     * <p>
     * 一个值承担两个职责 (JSch 语义): ① TCP connect 超时 — {@code setTimeout} 在
     * {@code connect()} 之前调用时, JSch 无参 {@code connect()} 内部走
     * {@code connect(this.timeout)}, {@code Util.createSocket} 走显式超时分支;
     * ② 连接建立后的 socket 读超时 (SO_TIMEOUT) — 认证 / banner 等读操作单次封顶.
     * <p>
     * 本类不是 Spring bean (5 处 {@code new} 创建: Pipeline / process / systemd),
     * 采用"启动期写一次"模式: {@link SshTaskPipeline} 构造时从配置设置, 进程内所有
     * 创建路径共享同一值. volatile 保证跨线程可见.
     */
    private static volatile long connectTimeoutMs = 15_000;

    /** 启动期由 Pipeline 从 {@code stone-plus.ssh.connect-timeout} 调用, 幂等. */
    public static void setConnectTimeoutMs(long ms) {
        if (ms > 0) {
            connectTimeoutMs = ms;
        }
    }

    private final HostIdentity identity;
    private final String password;
    private final Properties config;

    private Session session;

    public JschSshConnection(HostIdentity identity, String password) {
        this(identity, password, defaultConfig());
    }

    public JschSshConnection(HostIdentity identity, String password, Properties config) {
        this.identity = identity;
        this.password = password;
        this.config = config;
        connect();
    }

    private static Properties defaultConfig() {
        Properties p = new Properties();
        p.put("StrictHostKeyChecking", "no");
        p.put("PreferredAuthentications", "password");
        // 不设 compression.*: JSch 默认压缩需要 jzlib 依赖, pom 未引入. DEMO 阶段不开压缩.
        // JSch 0.1.55 默认 key exchange 算法太老 (group1-sha1), OpenSSH 7+ 已禁用,
        // 会导致"connection is closed by foreign host". 显式指定现代算法:
        p.put("kex", "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,"
                + "diffie-hellman-group-exchange-sha256,"
                + "diffie-hellman-group14-sha256,diffie-hellman-group14-sha1");
        return p;
    }

    /** 建立 SSH 连接. 构造时已自动调用, 业务侧无需再调. */
    private void connect() {
        if (session != null && session.isConnected()) return;
        try {
            session = JSCH.getSession(identity.user(), identity.ip(), identity.port());
            session.setPassword(password);
            session.setConfig(config);
            // 同一个 timeout 值双重职责: TCP connect 超时 + 连接后 socket 读超时 (见字段注释)
            session.setTimeout((int) connectTimeoutMs);
            session.connect();
            log.debug("SSH 连接成功: {}", identity);
        } catch (Exception e) {
            // 清理半建立的 session, 避免泄露
            if (session != null) {
                try { session.disconnect(); } catch (Exception ignored) { }
                session = null;
            }
            throw new SshException("SSH 连接失败: " + identity, e);
        }
    }

    @Override
    public HostIdentity identity() {
        return identity;
    }

    @Override
    public boolean isConnected() {
        return session != null && session.isConnected();
    }

    // ============== Command ==============

    @Override
    public CommandResult exec(String command, String input, long timeoutMs) {
        ensureConnected();
        ChannelExec channel = null;
        long start = System.currentTimeMillis();
        try {
            channel = (ChannelExec) session.openChannel("exec");
            channel.setCommand(command);
            // JSch 0.1.55: 必须在 connect 前通过 setInputStream 设置 stdin,
            // connect 后再 getOutputStream().write() 无法可靠送达远端 (sudo -S 看到 EOF).
            if (input != null) {
                channel.setInputStream(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
            } else {
                channel.setInputStream(null);
            }

            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            channel.setOutputStream(stdout);
            channel.setErrStream(stderr);
            channel.connect(Math.toIntExact(timeoutMs));

            // 轮询等待
            long deadline = start + timeoutMs;
            while (!channel.isClosed()) {
                if (System.currentTimeMillis() > deadline) {
                    channel.disconnect();
                    throw new SshException("命令执行超时: " + command);
                }
                Thread.sleep(50);
            }

            int exit = channel.getExitStatus();
            return new CommandResult(exit,
                    stdout.toString(StandardCharsets.UTF_8),
                    stderr.toString(StandardCharsets.UTF_8),
                    System.currentTimeMillis() - start);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SshException("命令执行被中断: " + command, e);
        } catch (SshException e) {
            // 已带具体语义的 SshException (e.g. "命令执行超时") 不重新包装, 保留 timeout/interrupted 等关键词
            // 否则 FailureCategory.classify 只能匹配到泛化的 "命令执行失败", 错失 timeout 分类
            throw e;
        } catch (Exception e) {
            throw new SshException("命令执行失败: " + command, e);
        } finally {
            if (channel != null) channel.disconnect();
        }
    }

    // ============== 关闭 ==============

    @Override
    public void close() {
        try {
            if (session != null && session.isConnected()) session.disconnect();
        } catch (Exception ignored) { }
    }

    private void ensureConnected() {
        if (!isConnected()) {
            throw new SshException("SSH 未连接: " + identity);
        }
    }
}
