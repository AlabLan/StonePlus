package io.github.alablan.stoneplus.support;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * SSH 测试目标属性绑定.
 * <p>
 * 默认指向本地 sshd-test 容器 (localhost:2222, testuser/testpass123).
 * 可被 env var {@code TEST_SSHD_HOST/PORT/USER/PASSWORD} 覆盖 (切到真实远端主机).
 * <p>
 * 测试侧约定:
 * <ul>
 *   <li>{@link IntegrationTestBase#createAccount} 用此明文密码加密入库</li>
 *   <li>in-JVM sshd 启动时用此 user/password 配置 PasswordAuthenticator</li>
 *   <li>容器/真实主机测试直接连此 host:port 验证真实 SSH 协议</li>
 * </ul>
 * <p>
 * 仅在 test profile 激活时注册, 不会污染 main 应用.
 *
 * @author Yanglf
 */
@Data
@Component
@Profile("test")
@ConfigurationProperties(prefix = "sshd.test")
public class SshdTestProperties {

    /** SSH 主机 (容器: 127.0.0.1; 真实主机: env TEST_SSHD_HOST) */
    private String host = "127.0.0.1";

    /** SSH 端口 (容器: 2222; 真实主机: 22) */
    private int port = 2222;

    /** SSH 用户名 (容器: testuser; 真实主机: 目标账号) */
    private String user = "testuser";

    /** SSH 明文密码, 与 host_account.password encrypt 互解 */
    private String password = "testpass123";
}
