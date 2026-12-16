package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GetExpireTimeOperation} Spring 装配烟囱测试.
 * <p>
 * 验证 Operation bean 被 Spring 正确发现, 且 4 个 SPI 组件 (name/configType/summaryType
 * + targetResolver/resultHandler) 装配正确. 简单 smoke test, 实际执行逻辑由其他 IT 覆盖.
 *
 * @author Yanglf
 */
class GetExpireTimeOperationWiringIT extends IntegrationTestBase {

    @Autowired GetExpireTimeOperation getExpireTimeOp;
    @Autowired SshOperationRegistry registry;

    @Test
    @DisplayName("name() = 'getExpireTime'")
    void nameIsGetExpireTime() {
        assertThat(getExpireTimeOp.name()).isEqualTo("getExpireTime");
    }

    @Test
    @DisplayName("configType = GetExpireTimeConfig.class")
    void configTypeIsGetExpireTimeConfig() {
        assertThat(getExpireTimeOp.configType()).isEqualTo(GetExpireTimeConfig.class);
    }

    @Test
    @DisplayName("summaryType = OperationSummary.class")
    void summaryTypeIsOperationSummary() {
        assertThat(getExpireTimeOp.summaryType()).isEqualTo(OperationSummary.class);
    }

    @Test
    @DisplayName("targetResolver 装配为 AccountExpireTimeTargetResolver")
    void targetResolverWired() {
        assertThat(getExpireTimeOp.targetResolver())
                .isInstanceOf(AccountExpireTimeTargetResolver.class);
    }

    @Test
    @DisplayName("resultHandler 装配为 GetExpireTimeResultHandler")
    void resultHandlerWired() {
        assertThat(getExpireTimeOp.resultHandler())
                .isInstanceOf(GetExpireTimeResultHandler.class);
    }

    @Test
    @DisplayName("description 包含 chage 关键字")
    void descriptionMentionsChage() {
        assertThat(getExpireTimeOp.description())
                .containsIgnoringCase("chage");
    }

    @Test
    @DisplayName("SshOperationRegistry 能查到此 Operation")
    void registeredInSshOperationRegistry() {
        Optional<SshOperation<?, ?>> found = registry.find("getExpireTime");
        assertThat(found).isPresent();
        assertThat(found.get()).isSameAs(getExpireTimeOp);
    }
}