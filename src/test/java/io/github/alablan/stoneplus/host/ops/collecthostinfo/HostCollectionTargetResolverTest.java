package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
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
import static org.mockito.Mockito.when;

/**
 * {@link HostCollectionTargetResolver} 单元测试 (mock IHostService + IHostAccountService).
 * <p>
 * 重点覆盖自动选账号算法 (可连接性优先, 权限其次):
 * <ul>
 *   <li>root 密码错 (FAILED) + sudo_pass 成功 (SUCCESS) → 选 sudo_pass</li>
 *   <li>极端: 仅普通账号可连 (其余 FAILED) → 选普通账号 (采集命令免 sudo)</li>
 *   <li>全部未检查 (lastCheckResult=null) → 退化按权限降序选 root (兼容旧行为)</li>
 *   <li>多个 SUCCESS → SUCCESS 内按权限降序 (选 root)</li>
 *   <li>单台显式指定 accountId → 用指定账号 (override)</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class HostCollectionTargetResolverTest {

    @Mock IHostService hostService;
    @Mock IHostAccountService accountService;

    @InjectMocks HostCollectionTargetResolver resolver;

    private static Host host(String id, String ip) {
        Host h = new Host();
        h.setId(id);
        h.setIp(ip);
        h.setSshPort(22);
        h.setStatus(HostStatus.VERIFIED);
        return h;
    }

    private static HostAccount account(String username, AccountType type, CheckResult lastCheckResult) {
        HostAccount a = new HostAccount();
        a.setUsername(username);
        a.setAccountType(type);
        a.setLastCheckResult(lastCheckResult);
        // 凭据降级链构建 (FallbackChains) 会剔除无密码账号 — 生产 host_account 必有加密密码,
        // 夹具同步补上 (2026-09-11)
        a.setPassword("enc-pwd");
        return a;
    }

    /** 单台 hostIds 模式 resolve, 返回首个 identity (测试只配 1 台). */
    private HostIdentity resolveSingle(CollectHostInfoConfig config) {
        List<HostIdentity> ids = resolver.resolve(config);
        assertThat(ids).as("应有 1 个 identity").hasSize(1);
        return ids.get(0);
    }

    @Test
    @DisplayName("root 密码错 (FAILED) + sudo_pass 成功 (SUCCESS) -> 选 sudo_pass")
    void preferHealthyOverPrivilege() {
        Host h = host("h1", "10.0.0.1");
        when(hostService.getById("h1")).thenReturn(h);
        when(accountService.listByHostId("h1")).thenReturn(List.of(
                account("root", AccountType.ROOT, CheckResult.FAILED),
                account("srv_app", AccountType.SUDO_PASS, CheckResult.SUCCESS)));

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));

        assertThat(resolveSingle(config).user()).isEqualTo("srv_app");
    }

    @Test
    @DisplayName("极端: 仅普通账号可连 (高权限全 FAILED) -> 选普通账号, 采集命令免 sudo")
    void normalAccountOnly_stillCollects() {
        Host h = host("h1", "10.0.0.1");
        when(hostService.getById("h1")).thenReturn(h);
        when(accountService.listByHostId("h1")).thenReturn(List.of(
                account("root", AccountType.ROOT, CheckResult.FAILED),
                account("srv_app", AccountType.SUDO_PASS, CheckResult.FAILED),
                account("app_user", AccountType.NORMAL, CheckResult.SUCCESS)));

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));

        assertThat(resolveSingle(config).user()).isEqualTo("app_user");
    }

    @Test
    @DisplayName("全部账号未检查 (lastCheckResult=null) -> 退化按权限降序选 root (兼容旧行为)")
    void noCheckHistory_fallsBackToPrivilege() {
        Host h = host("h1", "10.0.0.1");
        when(hostService.getById("h1")).thenReturn(h);
        when(accountService.listByHostId("h1")).thenReturn(List.of(
                account("app_user", AccountType.NORMAL, null),
                account("srv_app", AccountType.SUDO_PASS, null),
                account("root", AccountType.ROOT, null)));

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));

        assertThat(resolveSingle(config).user()).isEqualTo("root");
    }

    @Test
    @DisplayName("多个 SUCCESS 账号 -> SUCCESS 池内按权限降序 (选 root)")
    void multipleHealthy_preferHigherPrivilege() {
        Host h = host("h1", "10.0.0.1");
        when(hostService.getById("h1")).thenReturn(h);
        when(accountService.listByHostId("h1")).thenReturn(List.of(
                account("app_user", AccountType.NORMAL, CheckResult.SUCCESS),
                account("srv_app", AccountType.SUDO_PASS, CheckResult.SUCCESS),
                account("root", AccountType.ROOT, CheckResult.SUCCESS)));

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));

        assertThat(resolveSingle(config).user()).isEqualTo("root");
    }

    @Test
    @DisplayName("单台显式指定 accountId -> 用指定账号 (override), 即使它不是 SUCCESS")
    void explicitAccountId_overridesAlgorithm() {
        Host h = host("h1", "10.0.0.1");
        HostAccount target = account("srv_app", AccountType.SUDO_PASS, CheckResult.FAILED);
        target.setId("acc_sudo");
        when(hostService.getById("h1")).thenReturn(h);
        when(accountService.listByHostId("h1")).thenReturn(List.of(
                account("root", AccountType.ROOT, CheckResult.SUCCESS),
                target));

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));
        config.setAccountId("acc_sudo");

        assertThat(resolveSingle(config).user()).isEqualTo("srv_app");
    }

    @Test
    @DisplayName("DISABLED 主机被硬排除, 不生成 identity")
    void disabledHost_skipped() {
        Host h = host("h1", "10.0.0.1");
        h.setStatus(HostStatus.DISABLED);
        when(hostService.getById("h1")).thenReturn(h);

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of("h1"));

        assertThat(resolver.resolve(config)).isEmpty();
    }
}
