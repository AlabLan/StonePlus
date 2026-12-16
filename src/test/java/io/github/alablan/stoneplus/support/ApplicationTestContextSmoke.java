package io.github.alablan.stoneplus.support;

import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stage 1 smoke test: 验证 Spring 上下文能加载, Flyway 跑 V1+V2, 8 张表创建, key Bean 注册.
 * <p>
 * 跑法: {@code mvn test -Dtest=ApplicationTestContextSmoke -DfailIfNoTests=false}
 * <p>
 * 不依赖 SSH / MockMvc, 仅做基础设施连通性检查.
 *
 * @author Yanglf
 */
class ApplicationTestContextSmoke extends IntegrationTestBase {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void springContextLoads() {
        // 8 张表都存在 (Flyway 跑过的)
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = DATABASE()",
                Integer.class);
        assertThat(tableCount)
                .as("stone_plus_test 应有 8 张表 (Flyway V1+V2)")
                .isGreaterThanOrEqualTo(8);
    }

    @Test
    void sshdTestPropertiesLoaded() {
        // SshdTestProperties @ConfigurationProperties 绑定到 application-test.yml
        assertThat(sshdProps.getHost()).isEqualTo("127.0.0.1");
        assertThat(sshdProps.getPort()).isEqualTo(2222);
        assertThat(sshdProps.getUser()).isEqualTo("testuser");
        assertThat(sshdProps.getPassword()).isEqualTo("testpass123");
    }

    @Test
    void sshOperationRegistryHasOps() {
        // SshOperationRegistry 自动收集 @Component SshOperation
        SshOperationRegistry registry = applicationContext.getBean(SshOperationRegistry.class);
        List<String> names = registry.names();
        assertThat(names)
                .as("应至少有 checkSsh 和 collectHostInfo 两个 Operation")
                .contains("checkSsh", "collectHostInfo");
    }
}
