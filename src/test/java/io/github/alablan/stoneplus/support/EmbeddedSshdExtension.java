package io.github.alablan.stoneplus.support;

import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;

/**
 * JUnit 5 扩展: 在 JVM 内启动一个 Apache MINA SSHD 实例,供 SSH 集成测试使用.
 * <p>
 * 设计要点:
 * <ul>
 *   <li><b>JVM 单例</b>: static 字段, 整个测试 JVM 只启动一次, 跨多个测试类复用 (用户要求)
 *   <li><b>随机端口</b>: setPort(0), 由 OS 分配, 避免端口冲突
 *   <li><b>内存 host key</b>: 启动时生成 2048 位 RSA, 临时文件缓存, 跨测试类复用
 *   <li><b>凭据可覆盖</b>: 通过 {@link #setCredentials} 切换用户名/密码 (默认 testuser/testpass123)
 *   <li><b>命令可热替换</b>: 通过 {@link #commands} 替换 CannedCommands, 下一个 SSH 会话生效
 *   <li><b>JVM 关闭清理</b>: shutdown hook 停止 server, 防止 test runner hang
 * </ul>
 *
 * <h2>使用方式</h2>
 * <pre>{@code
 *   @ExtendWith(EmbeddedSshdExtension.class)
 *   class MySshTest extends IntegrationTestBase {
 *       @Test void test() {
 *           EmbeddedSshdExtension.commands(CannedCommands.builder()
 *               .on("echo OK", CannedCommands.Output.ok())
 *               .build());
 *           // SshTaskPipeline 会通过 HostIdentity(127.0.0.1, testuser, port) 连过来
 *       }
 *   }
 * }</pre>
 *
 * @author Yanglf
 */
@Slf4j
public class EmbeddedSshdExtension implements BeforeAllCallback, AfterAllCallback {

    private static final Object LOCK = new Object();
    private static SshServer server;
    private static int port;
    private static String user = "testuser";
    private static String password = "testpass123";
    private static volatile CannedCommands commands = CannedCommands.empty();
    private static KeyPair keyPair;
    private static Path hostKeyFile;

    // ============== 公共 API (测试类调用) ==============

    /** 已绑定的 SSH 端口 (随机). 0 表示尚未启动. */
    public static int port() {
        return port;
    }

    /** 已绑定的 SSH 用户名. */
    public static String user() {
        return user;
    }

    /** 已绑定的 SSH 明文密码. */
    public static String password() {
        return password;
    }

    /** 当前 CannedCommands 引用. 直接 mutate (如 commands.on(...)) 也生效. */
    public static CannedCommands commands() {
        return commands;
    }

    /** 替换 CannedCommands. 下一个 SSH 会话生效. */
    public static void commands(CannedCommands newCommands) {
        commands = newCommands;
        if (server != null) {
            // hot-swap: 重设 CommandFactory 即可
            server.setCommandFactory(newCommands.toCommandFactory());
            log.debug("[EmbeddedSshd] 已替换 CannedCommands");
        }
    }

    /** 覆盖用户名/密码. PasswordAuthenticator 立即重设. */
    public static void setCredentials(String newUser, String newPassword) {
        user = newUser;
        password = newPassword;
        if (server != null) {
            // 接受任意 username, 只要密码匹配
            server.setPasswordAuthenticator((u, p, session) -> newPassword.equals(p));
            log.debug("[EmbeddedSshd] 已更新凭据: user={}", newUser);
        }
    }

    // ============== JUnit 5 生命周期 ==============

    @Override
    public void beforeAll(ExtensionContext context) {
        synchronized (LOCK) {
            if (server == null) {
                startServer();
                Runtime.getRuntime().addShutdownHook(new Thread(EmbeddedSshdExtension::stopServer,
                        "embedded-sshd-shutdown"));
            }
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        // 故意不停止 server. 同一 JVM 内后续测试类继续复用.
        // JVM 退出时 shutdown hook 兜底清理.
    }

    // ============== 内部 ==============

    private static void startServer() {
        try {
            // 1. 主机密钥 — 临时文件, 首次启动 provider 自己生成 RSA 2048
            hostKeyFile = Files.createTempFile("stoneplus-sshd-hostkey-", ".pem");
            hostKeyFile.toFile().deleteOnExit();
            KeyPairProvider provider = createKeyPairProvider(hostKeyFile);

            // 2. server
            server = SshServer.setUpDefaultServer();
            server.setPort(0);  // OS 随机分配
            server.setKeyPairProvider(provider);
            server.setPasswordAuthenticator((u, p, session) -> {
                // 接受任意 username, 只要密码匹配 (便于多账号并发测试)
                // 也仍然接受与默认 user 一致的 username (兼容单用户场景)
                return password.equals(p);
            });
            server.setCommandFactory(commands.toCommandFactory());
            // 禁用 shell (我们只测 command exec 模式)
            server.setShellFactory(null);
            // 启动
            server.start();
            port = server.getPort();
            log.info("[EmbeddedSshd] 已启动 in-JVM sshd: port={} user={}", port, user);
        } catch (IOException e) {
            throw new IllegalStateException("启动 in-JVM sshd 失败", e);
        }
    }

    private static void stopServer() {
        synchronized (LOCK) {
            if (server != null) {
                try {
                    server.stop();
                    log.info("[EmbeddedSshd] 已停止");
                } catch (IOException e) {
                    log.warn("[EmbeddedSshd] 停止异常", e);
                } finally {
                    server = null;
                    port = 0;
                }
            }
        }
    }

    /**
     * 创建 SSH 主机密钥 Provider.
     * <p>
     * Apache MINA 2.13.2 的 {@link SimpleGeneratorHostKeyProvider} 接收 {@link java.nio.file.Path},
     * 首次加载时若文件不存在则生成新 RSA 2048 密钥并写入文件. 后续启动复用同一临时文件,
     * 避免每个测试类重新生成 (RSA 生成 ~1s).
     */
    private static KeyPairProvider createKeyPairProvider(Path keyFile) {
        SimpleGeneratorHostKeyProvider provider = new SimpleGeneratorHostKeyProvider(keyFile);
        provider.setAlgorithm("RSA");
        provider.setKeySize(2048);
        return provider;
    }
}
