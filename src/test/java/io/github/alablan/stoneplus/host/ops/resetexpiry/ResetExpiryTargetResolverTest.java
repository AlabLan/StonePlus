package io.github.alablan.stoneplus.host.ops.resetexpiry;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * {@link ResetExpiryTargetResolver} 单元测试 (mock IHostService + IHostAccountService).
 * <p>
 * 重点覆盖 executor (操作账号) 选择算法 — 可连接性优先, 权限其次:
 * <ul>
 *   <li>NORMAL 目标: root 密码错 (FAILED) + sudo_pass 成功 (SUCCESS) → 选 sudo_pass 代操作</li>
 *   <li>ROOT 目标自身密码错 (FAILED) + sudo_pass 成功 → 退化为 sudo_pass 代操作</li>
 *   <li>ROOT 目标自身成功 (SUCCESS) → 保持自操作 (选自身)</li>
 *   <li>全部未检查 → 退化按权限降序选 root</li>
 *   <li>无 canSudo 账号 → noExecutorKeys 标记, identity 用目标自身 (快速失败)</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class ResetExpiryTargetResolverTest {

    @Mock IHostService hostService;
    @Mock IHostAccountService accountService;

    @InjectMocks ResetExpiryTargetResolver resolver;

    private static HostAccount account(String id, String hostId, String ip, String username,
                                       AccountType type, CheckResult lastCheckResult) {
        HostAccount a = new HostAccount();
        a.setId(id);
        a.setHostId(hostId);
        a.setIp(ip);
        a.setUsername(username);
        a.setAccountType(type);
        a.setLastCheckResult(lastCheckResult);
        // 凭据降级链构建 (FallbackChains) 会剔除无密码账号 — 生产 host_account 必有加密密码,
        // 夹具同步补上 (2026-09-11)
        a.setPassword("enc-pwd");
        return a;
    }

    /** accountIds 模式跑 resolve, 返回 identity 列表 (与 target 顺序一致). */
    private List<HostIdentity> resolve(ResetExpiryConfig config) {
        return resolver.resolve(config);
    }

    @Test
    @DisplayName("NORMAL 目标: root 密码错 + sudo_pass 成功 -> executor=sudo_pass (可连接性优先)")
    void normalTarget_prefersHealthyExecutor() {
        HostAccount target = account("t1", "h1", "10.0.0.1", "app_user", AccountType.NORMAL, null);
        HostAccount root = account("a_root", "h1", "10.0.0.1", "root", AccountType.ROOT, CheckResult.FAILED);
        HostAccount sudo = account("a_sudo", "h1", "10.0.0.1", "srv_app", AccountType.SUDO_PASS, CheckResult.SUCCESS);
        Host h = new Host();
        h.setIp("10.0.0.1");
        h.setSshPort(22);

        when(accountService.listByIds(List.of("t1"))).thenReturn(List.of(target));
        when(accountService.listByHostId("h1")).thenReturn(List.of(target, root, sudo));
        when(hostService.getByIp("10.0.0.1")).thenReturn(h);

        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setAccountIds(List.of("t1"));

        List<HostIdentity> ids = resolve(config);
        assertThat(ids).hasSize(1);
        // SSH 连接用 executor 身份
        assertThat(ids.get(0).user()).isEqualTo("srv_app");
        // targetInfo 记录 executor 为 sudo_pass
        TargetInfo info = config.getTargetInfoByOperatorKey().get(ids.get(0).toString());
        assertThat(info.executorType()).isEqualTo(AccountType.SUDO_PASS);
        assertThat(info.executorAccountId()).isEqualTo("a_sudo");
        assertThat(config.getNoOperatorIdentityKeys()).isEmpty();
    }

    @Test
    @DisplayName("ROOT 目标自身密码错 + sudo_pass 成功 -> 退化为 sudo_pass 代操作")
    void rootTarget_brokenRoot_fallsBackToSudoPass() {
        HostAccount target = account("t1", "h1", "10.0.0.1", "root", AccountType.ROOT, CheckResult.FAILED);
        HostAccount sudo = account("a_sudo", "h1", "10.0.0.1", "srv_app", AccountType.SUDO_PASS, CheckResult.SUCCESS);
        Host h = new Host();
        h.setIp("10.0.0.1");
        h.setSshPort(22);

        when(accountService.listByIds(List.of("t1"))).thenReturn(List.of(target));
        when(accountService.listByHostId("h1")).thenReturn(List.of(target, sudo));
        when(hostService.getByIp("10.0.0.1")).thenReturn(h);

        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setAccountIds(List.of("t1"));

        List<HostIdentity> ids = resolve(config);
        assertThat(ids).hasSize(1);
        assertThat(ids.get(0).user()).isEqualTo("srv_app");
        // 目标仍是 root, executor 是 sudo_pass (sudo -S chage -d ... root)
        TargetInfo info = config.getTargetInfoByOperatorKey().get(ids.get(0).toString());
        assertThat(info.targetUsername()).isEqualTo("root");
        assertThat(info.executorType()).isEqualTo(AccountType.SUDO_PASS);
    }

    @Test
    @DisplayName("ROOT 目标自身可连 (SUCCESS) -> 保持自操作, executor=root")
    void rootTarget_healthy_staysSelfOperated() {
        HostAccount root = account("t1", "h1", "10.0.0.1", "root", AccountType.ROOT, CheckResult.SUCCESS);
        Host h = new Host();
        h.setIp("10.0.0.1");
        h.setSshPort(22);

        when(accountService.listByIds(List.of("t1"))).thenReturn(List.of(root));
        when(accountService.listByHostId("h1")).thenReturn(List.of(root));
        when(hostService.getByIp("10.0.0.1")).thenReturn(h);

        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setAccountIds(List.of("t1"));

        List<HostIdentity> ids = resolve(config);
        assertThat(ids).hasSize(1);
        assertThat(ids.get(0).user()).isEqualTo("root");
        TargetInfo info = config.getTargetInfoByOperatorKey().get(ids.get(0).toString());
        assertThat(info.executorType()).isEqualTo(AccountType.ROOT);
        assertThat(info.executorAccountId()).isEqualTo("t1");
    }

    @Test
    @DisplayName("全部账号未检查 (lastCheckResult=null) -> 退化按权限降序选 root")
    void noCheckHistory_fallsBackToHighestPrivilege() {
        HostAccount target = account("t1", "h1", "10.0.0.1", "app_user", AccountType.NORMAL, null);
        HostAccount sudo = account("a_sudo", "h1", "10.0.0.1", "srv_app", AccountType.SUDO_PASS, null);
        HostAccount root = account("a_root", "h1", "10.0.0.1", "root", AccountType.ROOT, null);
        Host h = new Host();
        h.setIp("10.0.0.1");
        h.setSshPort(22);

        when(accountService.listByIds(List.of("t1"))).thenReturn(List.of(target));
        when(accountService.listByHostId("h1")).thenReturn(List.of(target, sudo, root));
        when(hostService.getByIp("10.0.0.1")).thenReturn(h);

        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setAccountIds(List.of("t1"));

        List<HostIdentity> ids = resolve(config);
        assertThat(ids).hasSize(1);
        assertThat(ids.get(0).user()).isEqualTo("root");
    }

    @Test
    @DisplayName("NORMAL 目标 + 无任何 canSudo 账号 -> noExecutorKeys 标记, identity 用目标自身 (快速失败)")
    void normalTarget_noSudoer_marksNoExecutor() {
        HostAccount target = account("t1", "h1", "10.0.0.1", "app_user", AccountType.NORMAL, CheckResult.SUCCESS);
        Host h = new Host();
        h.setIp("10.0.0.1");
        h.setSshPort(22);

        when(accountService.listByIds(List.of("t1"))).thenReturn(List.of(target));
        when(accountService.listByHostId("h1")).thenReturn(List.of(target));
        when(hostService.getByIp("10.0.0.1")).thenReturn(h);

        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setAccountIds(List.of("t1"));

        List<HostIdentity> ids = resolve(config);
        assertThat(ids).hasSize(1);
        // 无 executor: identity 用目标自身, 且标记 noExecutor (Task 快速失败)
        assertThat(ids.get(0).user()).isEqualTo("app_user");
        assertThat(config.getNoOperatorIdentityKeys()).containsExactly(ids.get(0).toString());
        Map<String, TargetInfo> infos = config.getTargetInfoByOperatorKey();
        assertThat(infos.get(ids.get(0).toString()).executorType()).isNull();
    }
}
