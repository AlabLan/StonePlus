package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.service.ScheduleTargetResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ScheduleTargetResolver} 单元测试 (mock service 层).
 * <p>
 * 职责边界: 只做 mode 分派 (ALL → 全集语义 / SPECIFY → listByIds 宽容批量查),
 * 空集/已删 ID 的宽容由上游 selectBatchIds 静默忽略保证 (此处验证委托关系).
 *
 * @author Yanglf
 */
class ScheduleTargetResolverTest {

    private final IHostAccountService accountService = mock(IHostAccountService.class);
    private final IHostService hostService = mock(IHostService.class);
    private final ScheduleTargetResolver resolver = new ScheduleTargetResolver(accountService, hostService);

    @Test
    @DisplayName("账号 ALL -> listAllCheckable(null)")
    void accountAllDelegates() {
        when(accountService.listAllCheckable(null)).thenReturn(List.of(new HostAccount()));
        assertThat(resolver.resolveAccountTargets(TargetFilter.all())).hasSize(1);
        verify(accountService).listAllCheckable(null);
    }

    @Test
    @DisplayName("账号 SPECIFY -> listByIds (宽容批量查)")
    void accountSpecifyDelegates() {
        resolver.resolveAccountTargets(TargetFilter.specify(List.of("a1", "a2")));
        verify(accountService).listByIds(List.of("a1", "a2"));
    }

    @Test
    @DisplayName("主机 ALL -> listAllNeedingCollection(false)")
    void hostAllDelegates() {
        when(hostService.listAllNeedingCollection(false)).thenReturn(List.of(new Host()));
        assertThat(resolver.resolveHostTargets(TargetFilter.all())).hasSize(1);
        verify(hostService).listAllNeedingCollection(false);
    }

    @Test
    @DisplayName("主机 SPECIFY -> listByIds")
    void hostSpecifyDelegates() {
        resolver.resolveHostTargets(TargetFilter.specify(List.of("h1")));
        verify(hostService).listByIds(List.of("h1"));
    }

    @Test
    @DisplayName("null filter -> 空集 (不触碰 service)")
    void nullFilterReturnsEmpty() {
        assertThat(resolver.resolveAccountTargets(null)).isEmpty();
        assertThat(resolver.resolveHostTargets(null)).isEmpty();
        verifyNoInteractions(accountService, hostService);
    }

    @Test
    @DisplayName("账号 EXPIRING_WITHIN -> 仅命中 N 天内 (含已过期), 永不过期排除")
    void accountExpiringWithinFilters() {
        Instant now = Instant.now();
        HostAccount expired = accountWithExpireTime(now.minus(1, ChronoUnit.DAYS));   // 已过期 → 命中
        HostAccount within = accountWithExpireTime(now.plus(3, ChronoUnit.DAYS));      // 3 天后 → 命中
        HostAccount beyond = accountWithExpireTime(now.plus(10, ChronoUnit.DAYS));     // 10 天后 → 排除
        HostAccount never = accountWithExpireTime(null);                               // 永不过期 → 排除

        when(accountService.listAllCheckable(null)).thenReturn(List.of(expired, within, beyond, never));

        List<HostAccount> result = resolver.resolveAccountTargets(TargetFilter.expiringWithin(7));

        assertThat(result).containsExactlyInAnyOrder(expired, within);
    }

    @Test
    @DisplayName("主机 EXPIRING_WITHIN -> 防御性空集 (不触碰 service)")
    void hostExpiringWithinReturnsEmpty() {
        assertThat(resolver.resolveHostTargets(TargetFilter.expiringWithin(7))).isEmpty();
        verifyNoInteractions(hostService);
    }

    // ============== SERVICE_REFERENCED 模式 (SPEC_SERVICE_REFERENCED_ACCOUNTS) ==============

    @Test
    @DisplayName("账号 SERVICE_REFERENCED -> listServiceReferenced (不经过 listAllCheckable; D3 委派锁)")
    void accountServiceReferencedDelegates() {
        // DISABLED 主机下的账号必须原样透出 —— D3: 动态范围不排除 DISABLED
        HostAccount activeHostAcc = new HostAccount();
        activeHostAcc.setId("acc-active");
        HostAccount disabledHostAcc = new HostAccount();
        disabledHostAcc.setId("acc-disabled");
        when(accountService.listServiceReferenced())
                .thenReturn(List.of(activeHostAcc, disabledHostAcc));

        List<HostAccount> result = resolver.resolveAccountTargets(TargetFilter.serviceReferenced());

        assertThat(result).containsExactly(activeHostAcc, disabledHostAcc);
        verify(accountService).listServiceReferenced();
        // 关键回归锁: 若有人误改成 listAllCheckable, 本用例立即失败 (D3)
        verify(accountService, never()).listAllCheckable();
        verify(accountService, never()).listAllCheckable(null);
    }

    @Test
    @DisplayName("主机 SERVICE_REFERENCED -> 防御性空集 (不触碰 service)")
    void hostServiceReferencedReturnsEmpty() {
        assertThat(resolver.resolveHostTargets(TargetFilter.serviceReferenced())).isEmpty();
        verifyNoInteractions(hostService);
    }

    // ============== LABEL 模式 (V6) ==============

    @Test
    @DisplayName("账号 LABEL -> 标签 id 并集 → listByIds 宽容批量查")
    void accountLabelDelegates() {
        when(accountService.listAccountIdsByLabelIds(List.of("lb-1", "lb-2")))
                .thenReturn(List.of("a1", "a2"));
        resolver.resolveAccountTargets(TargetFilter.label(List.of("lb-1", "lb-2")));
        verify(accountService).listAccountIdsByLabelIds(List.of("lb-1", "lb-2"));
        verify(accountService).listByIds(List.of("a1", "a2"));
    }

    @Test
    @DisplayName("主机 LABEL -> 标签 id 并集 → listByIds 宽容批量查")
    void hostLabelDelegates() {
        when(hostService.listHostIdsByLabelIds(List.of("lb-1"))).thenReturn(List.of("h1"));
        resolver.resolveHostTargets(TargetFilter.label(List.of("lb-1")));
        verify(hostService).listHostIdsByLabelIds(List.of("lb-1"));
        verify(hostService).listByIds(List.of("h1"));
    }

    private static HostAccount accountWithExpireTime(Instant expireTime) {
        HostAccount a = new HostAccount();
        a.setPasswordExpireTime(expireTime);
        return a;
    }
}
