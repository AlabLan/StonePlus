package io.github.alablan.stoneplus.ssh.shell;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;

/**
 * Shell 会话工厂 — Factory.
 * <p>
 * 职责边界刻意收窄到"把一条已认证的 SSH 连接变成 ShellSession":
 * <ul>
 *     <li><b>做</b>: 取凭据 → 建连 → 密码认证 → 装配 {@link MinaShellSession}</li>
 *     <li><b>不做</b>: 并发配额、会话登记、审计落库 — 那些是 {@code terminal} 包
 *         {@code ShellSessionManager} 的职责, 塞进来会让本类依赖业务包, 破坏分层约束</li>
 * </ul>
 *
 * <h2>凭据处理</h2>
 * <p>
 * 明文密码只在 {@code connectAndAuth} 调用期间存在于局部变量 (栈上),
 * <b>不写入任何实例字段、不做缓存</b> — 与 {@code HostCredentialProvider} 注释中
 * "不缓存解密后明文密码" 的约定保持一致, 避免明文长期驻留堆内存 (heap dump 泄漏).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
// WebShell 链路仍挂 terminal 开关: enabled=false 时本类不注册 (SshClient 单例由
// config/SshClientConfig 提供, 与 terminal 开关解耦 — 见 SPEC_FILE_MANAGEMENT §1.4)
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class ShellSessionFactory {

    /** 进程级单例 (含 NIO 线程池), 由 {@code SshClientConfig} 提供并托管生命周期 */
    private final SshClient client;
    private final CredentialProvider credentialProvider;
    private final StonePlusProperties properties;

    /**
     * 创建会话 — 使用配置中的默认 PTY 参数.
     *
     * @param id        会话标识 (由上层 Manager 生成, 与审计表主键同源)
     * @param identity  目标主机账号
     * @return 尚未 {@code start()} 的会话, 调用方负责启动
     */
    public ShellSession create(String id, HostIdentity identity) {
        return create(id, identity, defaultPtyConfig());
    }

    /**
     * 创建会话 — 自定义 PTY 参数.
     *
     * @param id        会话标识
     * @param identity  目标主机账号
     * @param ptyConfig PTY 参数; null 表示用默认值
     * @return 尚未 {@code start()} 的会话, 调用方负责启动
     * @throws SshException          连接 / 认证失败, 或取不到密码
     * @throws IllegalStateException 功能未启用
     */
    public ShellSession create(String id, HostIdentity identity, PtyConfig ptyConfig) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(identity, "identity must not be null");

        StonePlusProperties.Terminal cfg = properties.getTerminal();
        if (!cfg.isEnabled()) {
            throw new IllegalStateException("WebShell 功能未启用 (stone-plus.terminal.enabled=false)");
        }

        String password = credentialProvider.provide(identity);
        if (password == null) {
            // 不回显 identity 之外的细节, 避免成为账号枚举接口
            throw new SshException("无法获取主机密码: " + identity);
        }

        ClientSession session = connectAndAuth(identity, password, cfg.getConnectTimeout());
        return new MinaShellSession(id, session, identity, ptyConfig, cfg.getConnectTimeout());
    }

    /** 从配置构造默认 PTY 参数 */
    public PtyConfig defaultPtyConfig() {
        StonePlusProperties.Terminal.Pty pty = properties.getTerminal().getPty();
        return new PtyConfig(pty.getTerm(), pty.getColumns(), pty.getLines());
    }

    /**
     * 建连 + 密码认证.
     * <p>
     * 认证失败时<b>必须显式关闭已建立的 session</b>: 处于半认证状态的连接不会自动回收,
     * 会一直挂到心跳超时, 在高并发开终端的场景下会迅速堆积.
     */
    private ClientSession connectAndAuth(HostIdentity identity, String password, Duration timeout) {
        ClientSession session;
        try {
            session = client.connect(identity.user(), identity.ip(), identity.port())
                    .verify(timeout)
                    .getSession();
        } catch (Exception e) {
            throw new SshException("SSH 连接失败: " + identity, e);
        }

        try {
            session.addPasswordIdentity(password);
            // verify 只保证"在超时前返回结果", 不保证认证成功 — 必须自己判 isSuccess
            if (!session.auth().verify(timeout).isSuccess()) {
                throw new SshException("SSH 认证失败: " + identity);
            }
        } catch (SshException e) {
            quietlyClose(session);
            throw e;
        } catch (Exception e) {
            quietlyClose(session);
            throw new SshException("SSH 认证失败: " + identity, e);
        }

        log.debug("[shell] SSH 会话已认证: {}", identity);
        return session;
    }

    private void quietlyClose(ClientSession session) {
        try {
            if (session != null && session.isOpen()) {
                session.close(false);
            }
        } catch (Exception e) {
            log.debug("[shell] 关闭未认证 session 异常 (忽略): {}", e.toString());
        }
    }
}
