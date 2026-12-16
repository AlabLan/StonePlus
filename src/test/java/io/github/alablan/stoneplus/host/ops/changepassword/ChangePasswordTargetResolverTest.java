package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * changePassword 目标解析单元测试 — <b>SPEC §1.3 P0-1 回归锁</b>.
 * <p>
 * 核心断言: 同主机多目标时, 每个账号各自产出一个 {@code ResolvedTarget}, <b>targetId 互不相同</b>
 * (即便它们选中的 executor 身份完全一样). 这正是"批量改密漏改 + 假成功"的根因形态 ——
 * 若哪天有人把 resolveTargets 改回按 identityKey 索引, 本测试会立刻红.
 */
@ExtendWith(MockitoExtension.class)
class ChangePasswordTargetResolverTest {

    private static final String HOST_ID = "h1";
    private static final String IP = "10.0.0.1";

    @Mock
    private IHostService hostService;

    @Mock
    private IHostAccountService accountService;

    private ChangePasswordTargetResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new ChangePasswordTargetResolver(hostService, accountService);
    }

    /** 显式桩: 每个用例只声明自己真正依赖的交互 (STRICT_STUBS 下多打无用桩直接失败). */
    private void stubHostPort(int port) {
        Host host = new Host();
        host.setId(HOST_ID);
        host.setIp(IP);
        host.setSshPort(port);
        when(hostService.getByIp(IP)).thenReturn(host);
    }

    @Test
    void sameHostTwoAccounts_eachGetsOwnTargetId_despiteIdenticalExecutorIdentity() {
        // root(可 sudo, 校验成功) 与 app(普通账号) 同主机 —— 两者都会选中同一个 executor (root),
        // 于是 identity 完全相同, 只有 targetId 能区分它们
        HostAccount root = account("acc-root", "root", AccountType.ROOT, CheckResult.SUCCESS);
        HostAccount app = account("acc-app", "app", AccountType.NORMAL, null);
        when(accountService.listByIds(List.of("acc-root", "acc-app"))).thenReturn(List.of(root, app));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(root, app));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-root", "acc-app"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);

        assertThat(targets).hasSize(2);
        assertThat(targets).extracting(ResolvedTarget::targetId)
                .containsExactlyInAnyOrder("acc-root", "acc-app");
        // 两个目标的 identity 确实一样 (都走 root 上去) —— 这正是不按 targetId 索引就会漏改的场景
        assertThat(targets).extracting(ResolvedTarget::identity).containsOnly(
                new HostIdentity(IP, "root", 22));
        // 密码表 / 身份表按 accountId 索引, 一个都不能少
        assertThat(config.getTargetInfoByAccountId()).containsOnlyKeys("acc-root", "acc-app");
    }

    @Test
    void noPrivilegedAccountOnHost_marksFastFailAndUsesTargetIdentity() {
        HostAccount onlyNormal = account("acc-only", "app", AccountType.NORMAL, null);
        when(accountService.listByIds(List.of("acc-only"))).thenReturn(List.of(onlyNormal));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(onlyNormal));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-only"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);

        assertThat(targets).hasSize(1);
        assertThat(targets.getFirst().identity()).isEqualTo(new HostIdentity(IP, "app", 22));
        assertThat(config.getNoOperatorAccountIds()).containsExactly("acc-only");
        assertThat(config.getTargetInfoByAccountId().get("acc-only").executorType()).isNull();
    }

    @Test
    void snapshotsOldCipherAndBeforeExpire_forAudit() {
        HostAccount root = account("acc-root", "root", AccountType.ROOT, CheckResult.SUCCESS);
        root.setPassword("CIPHER-OLD");
        root.setPasswordExpireTime(Instant.parse("2026-10-01T00:00:00Z"));
        root.setPasswordExpirePending(false);
        when(accountService.listByIds(List.of("acc-root"))).thenReturn(List.of(root));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(root));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-root"));

        resolver.resolveTargets(config);

        TargetInfo ti = config.getTargetInfoByAccountId().get("acc-root");
        // 老密文与老过期时间只能在"还没动任何密码"的时刻取 —— resolve 就是那个时刻
        assertThat(ti.oldPasswordCipher()).isEqualTo("CIPHER-OLD");
        assertThat(ti.beforeExpireTime()).isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
        assertThat(ti.beforeNeverExpire()).isFalse();
    }

    @Test
    void neverExpireSnapshot_requiresBothNullTimeAndPendingFalse() {
        HostAccount never = account("acc-root", "root", AccountType.ROOT, CheckResult.SUCCESS);
        never.setPasswordExpireTime(null);
        never.setPasswordExpirePending(false);
        when(accountService.listByIds(List.of("acc-root"))).thenReturn(List.of(never));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(never));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-root"));

        resolver.resolveTargets(config);

        assertThat(config.getTargetInfoByAccountId().get("acc-root").beforeNeverExpire()).isTrue();
    }

    @Test
    void pendingTrueIsNotNeverExpire() {
        // NULL + pending=true = "还没查过", 不是"永不过期" —— 三态读错会把待查账号误标成 never
        HostAccount pending = account("acc-root", "root", AccountType.ROOT, null);
        pending.setPasswordExpireTime(null);
        pending.setPasswordExpirePending(true);
        when(accountService.listByIds(List.of("acc-root"))).thenReturn(List.of(pending));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(pending));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-root"));

        resolver.resolveTargets(config);

        assertThat(config.getTargetInfoByAccountId().get("acc-root").beforeNeverExpire()).isFalse();
    }

    @Test
    void fallbackChain_excludesPrimaryExecutor_only() {
        HostAccount root = account("acc-root", "root", AccountType.ROOT, CheckResult.SUCCESS);
        HostAccount sudo = account("acc-sudo", "deploy", AccountType.SUDO_PASS, CheckResult.SUCCESS);
        HostAccount app = account("acc-app", "app", AccountType.NORMAL, null);
        when(accountService.listByIds(List.of("acc-app"))).thenReturn(List.of(app));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(root, sudo, app));

        stubHostPort(22);
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-app"));

        resolver.resolveTargets(config);

        TargetInfo ti = config.getTargetInfoByAccountId().get("acc-app");
        // 主 executor = SUCCESS 组内 privilege 降序首位 => root
        assertThat(ti.executorType()).isEqualTo(AccountType.ROOT);
        // 降级链排除主 executor, 但 NORMAL 目标自身不在链里 (它本来就不能 sudo)
        assertThat(ti.fallbackExecutors()).extracting("username").containsExactly("deploy");
    }

    @Test
    void missingHost_fallsBackToDefaultPort() {
        HostAccount root = account("acc-root", "root", AccountType.ROOT, CheckResult.SUCCESS);
        // host 查不到 (孤儿账号) → 端口退化默认 22, 而不是整个解析失败
        when(hostService.getByIp(IP)).thenReturn(null);
        when(accountService.listByIds(List.of("acc-root"))).thenReturn(List.of(root));
        when(accountService.listByHostId(HOST_ID)).thenReturn(List.of(root));

        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setAccountIds(List.of("acc-root"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);

        assertThat(targets.getFirst().identity().port()).isEqualTo(22);
    }

    @Test
    void identitiesModeUnsupported_returnsEmptyInsteadOfGuessing() {
        ChangePasswordConfig config = new ChangePasswordConfig();
        config.setIdentities(List.of(new HostIdentity(IP, "root", 22)));

        assertThat(resolver.resolveTargets(config)).isEmpty();
    }

    // ============== helpers ==============

    private static HostAccount account(String id, String username, AccountType type, CheckResult lastCheck) {
        HostAccount a = new HostAccount();
        a.setId(id);
        a.setHostId(HOST_ID);
        a.setIp(IP);
        a.setUsername(username);
        a.setAccountType(type);
        a.setPassword("cipher-" + username);
        a.setLastCheckResult(lastCheck);
        return a;
    }
}
