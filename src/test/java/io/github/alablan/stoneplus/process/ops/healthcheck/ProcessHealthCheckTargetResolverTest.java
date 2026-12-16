package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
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
 * {@link ProcessHealthCheckTargetResolver} 批量解析单测 (2026-09-08 探活批量化).
 * <p>
 * 不依赖 Spring / MySQL, 纯 mock mapper. 锁定批量探活的核心契约:
 * <ul>
 *   <li>同主机多纳管 → 多个 ResolvedTarget, identity 重复但 targetId 不同 (不去重);</li>
 *   <li>已删纳管 / 关联 host·account 已删 → 宽容跳过;</li>
 *   <li>旧单值路径兼容 (processIds null → resolveOne 包装).</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class ProcessHealthCheckTargetResolverTest {

    @Mock ProcessManagedMapper processMapper;
    @Mock HostMapper hostMapper;
    @Mock HostAccountMapper accountMapper;

    @InjectMocks ProcessHealthCheckTargetResolver resolver;

    private static ProcessManaged pm(String id, String hostId, String accountId) {
        ProcessManaged e = new ProcessManaged();
        e.setId(id);
        e.setHostId(hostId);
        e.setAccountId(accountId);
        return e;
    }

    private static Host host(String id, int port) {
        Host h = new Host();
        h.setId(id);
        h.setSshPort(port);
        return h;
    }

    private static HostAccount account(String id, String ip, String user) {
        HostAccount a = new HostAccount();
        a.setId(id);
        a.setIp(ip);
        a.setUsername(user);
        return a;
    }

    @Test
    @DisplayName("批量: 同主机 3 个纳管 -> 3 个 ResolvedTarget, identity 相同但 targetId 不同")
    void batch_sameHost_returnsRepeatedIdentityDifferentTargetIds() {
        // 同一 host + account 下 3 个进程纳管 (identity 必然相同)
        when(processMapper.selectBatchIds(List.of("p1", "p2", "p3")))
                .thenReturn(List.of(pm("p1", "h1", "a1"), pm("p2", "h1", "a1"), pm("p3", "h1", "a1")));
        when(hostMapper.selectById("h1")).thenReturn(host("h1", 22));
        when(accountMapper.selectById("a1")).thenReturn(account("a1", "10.0.0.1", "appuser"));

        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessIds(List.of("p1", "p2", "p3"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);

        assertThat(targets).hasSize(3);
        // identity 全部相同 (同主机同账号)
        HostIdentity expected = new HostIdentity("10.0.0.1", "appuser", 22);
        assertThat(targets).allSatisfy(t -> assertThat(t.identity()).isEqualTo(expected));
        // targetId 各自不同 — Pipeline 才能区分该探活哪个进程
        assertThat(targets).extracting(ResolvedTarget::targetId)
                .containsExactlyInAnyOrder("p1", "p2", "p3");
    }

    @Test
    @DisplayName("批量: 同主机多账号 -> identity 不同 (账号区分), 不去重")
    void batch_multipleAccountsOnSameHost_distinctIdentities() {
        when(processMapper.selectBatchIds(List.of("p1", "p2")))
                .thenReturn(List.of(pm("p1", "h1", "a1"), pm("p2", "h1", "a2")));
        when(hostMapper.selectById("h1")).thenReturn(host("h1", 2222));
        when(accountMapper.selectById("a1")).thenReturn(account("a1", "10.0.0.1", "root"));
        when(accountMapper.selectById("a2")).thenReturn(account("a2", "10.0.0.1", "appuser"));

        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessIds(List.of("p1", "p2"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);

        assertThat(targets).hasSize(2);
        assertThat(targets.get(0).identity()).isNotEqualTo(targets.get(1).identity());
        assertThat(targets.get(0).identity().port()).isEqualTo(2222);
    }

    @Test
    @DisplayName("批量: 全部已删 -> 空集 (宽容, 不抛)")
    void batch_allDeleted_returnsEmpty() {
        when(processMapper.selectBatchIds(List.of("p1", "p2"))).thenReturn(List.of());

        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessIds(List.of("p1", "p2"));

        assertThat(resolver.resolveTargets(config)).isEmpty();
    }

    @Test
    @DisplayName("批量: 关联 host 已删 -> 该纳管跳过, 其余照常")
    void batch_hostDeleted_skipsEntry() {
        when(processMapper.selectBatchIds(List.of("p1", "p2")))
                .thenReturn(List.of(pm("p1", "h-missing", "a1"), pm("p2", "h1", "a1")));
        when(hostMapper.selectById("h-missing")).thenReturn(null);
        when(hostMapper.selectById("h1")).thenReturn(host("h1", 22));
        when(accountMapper.selectById("a1")).thenReturn(account("a1", "10.0.0.1", "appuser"));

        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessIds(List.of("p1", "p2"));

        List<ResolvedTarget> targets = resolver.resolveTargets(config);
        assertThat(targets).hasSize(1);
        assertThat(targets.get(0).targetId()).isEqualTo("p2");
    }

    @Test
    @DisplayName("旧单值路径 (processIds=null): resolveTargets 包装 resolve 结果, targetId=processId")
    void legacySingleValue_pathWrapsToResolvedTarget() {
        when(processMapper.selectById("p1")).thenReturn(pm("p1", "h1", "a1"));
        when(hostMapper.selectById("h1")).thenReturn(host("h1", 22));
        when(accountMapper.selectById("a1")).thenReturn(account("a1", "10.0.0.1", "appuser"));

        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessId("p1");  // 旧单值字段, processIds=null

        List<ResolvedTarget> targets = resolver.resolveTargets(config);
        assertThat(targets).hasSize(1);
        assertThat(targets.get(0).targetId()).isEqualTo("p1");
        assertThat(targets.get(0).identity()).isEqualTo(new HostIdentity("10.0.0.1", "appuser", 22));
    }

    @Test
    @DisplayName("旧单值路径: 全空 (serviceId=null + processIds=null) -> 空集")
    void legacyBothNull_returnsEmpty() {
        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        assertThat(resolver.resolveTargets(config)).isEmpty();
    }
}
