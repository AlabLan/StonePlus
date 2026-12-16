package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link AccountExpireTimeTargetResolver} 单元测试 (mock IHostService + IHostAccountService).
 * <p>
 * 覆盖矩阵:
 * <ul>
 *   <li>config.identities != null 且非空 → 直接返回 (不查 DB)</li>
 *   <li>config.identities == null → 调 listAllEnabled() + hostService.getByIp() 构造 identity</li>
 *   <li>config.identities == empty list → 同样走 listAllEnabled()</li>
 *   <li>host.sshPort == null → 端口默认 22</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class AccountExpireTimeTargetResolverTest {

    @Mock IHostService hostService;
    @Mock IHostAccountService accountService;

    @InjectMocks AccountExpireTimeTargetResolver resolver;

    @Test
    @DisplayName("config.identities 已显式指定 → 直接返回, 不调 listAllEnabled")
    void explicitIdentities_shortCircuits() {
        GetExpireTimeConfig config = new GetExpireTimeConfig();
        config.setIdentities(List.of(
                new HostIdentity("10.0.0.1", "root", 2222),
                new HostIdentity("10.0.0.2", "admin", 22)
        ));

        List<HostIdentity> result = resolver.resolve(config);

        assertThat(result).containsExactly(
                new HostIdentity("10.0.0.1", "root", 2222),
                new HostIdentity("10.0.0.2", "admin", 22));
        // 显式传入 → 不查 DB (只 mock 了 hostService/accountService, 没 stub 它们)
        // 如果走了 listAllEnabled 路径, 会抛 UnnecessaryStubbingException
    }

    @Test
    @DisplayName("config.identities == null → 调 listAllEnabled 展开, host.sshPort=2222 透传")
    void nullIdentities_expandsViaListAllEnabled() {
        // 准备 host + account
        Host host = new Host();
        host.setIp("10.0.0.1");
        host.setSshPort(2222);

        HostAccount acc = new HostAccount();
        acc.setIp("10.0.0.1");
        acc.setUsername("root");

        when(accountService.listAllEnabled()).thenReturn(List.of(acc));
        when(hostService.getByIp(eq("10.0.0.1"))).thenReturn(host);

        GetExpireTimeConfig config = new GetExpireTimeConfig();
        // identities 留空
        List<HostIdentity> result = resolver.resolve(config);

        assertThat(result).containsExactly(new HostIdentity("10.0.0.1", "root", 2222));
    }

    @Test
    @DisplayName("config.identities == emptyList → 同样走 listAllEnabled (区分 explicit-empty vs not-set)")
    void emptyIdentities_expandsViaListAllEnabled() {
        Host host = new Host();
        host.setIp("10.0.0.1");
        host.setSshPort(22);

        HostAccount acc = new HostAccount();
        acc.setIp("10.0.0.1");
        acc.setUsername("admin");

        when(accountService.listAllEnabled()).thenReturn(List.of(acc));
        when(hostService.getByIp(eq("10.0.0.1"))).thenReturn(host);

        GetExpireTimeConfig config = new GetExpireTimeConfig();
        config.setIdentities(List.of()); // 空 list
        List<HostIdentity> result = resolver.resolve(config);

        assertThat(result).containsExactly(new HostIdentity("10.0.0.1", "admin", 22));
    }

    @Test
    @DisplayName("host.sshPort == null → 端口默认 22")
    void nullSshPort_defaultsTo22() {
        Host host = new Host();
        host.setIp("10.0.0.1");
        host.setSshPort(null);

        HostAccount acc = new HostAccount();
        acc.setIp("10.0.0.1");
        acc.setUsername("root");
        acc.setAccountType(AccountType.ROOT);

        when(accountService.listAllEnabled()).thenReturn(List.of(acc));
        when(hostService.getByIp(eq("10.0.0.1"))).thenReturn(host);

        GetExpireTimeConfig config = new GetExpireTimeConfig();
        List<HostIdentity> result = resolver.resolve(config);

        assertThat(result).containsExactly(new HostIdentity("10.0.0.1", "root", 22));
    }
}