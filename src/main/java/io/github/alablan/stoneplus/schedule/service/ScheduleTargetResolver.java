package io.github.alablan.stoneplus.schedule.service;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 定时调度目标解析器 (只解析不提交).
 * <p>
 * 宽容语义 (仅定时路径): SPECIFY 部分 ID 已删 → selectBatchIds 静默忽略 → 过滤后跑剩下的;
 * 全消失 → 空集 → 由 {@link ScheduleTriggerService} 落 SKIPPED 终态. 手动路径
 * 的严格校验 (存在性 + DISABLED 拦截 + 空集抛异常) 语义不变.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class ScheduleTargetResolver {

    private final IHostAccountService accountService;
    private final IHostService hostService;

    /**
     * 账号类 op (checkSsh / getExpireTime / resetExpiry) 目标解析.
     * <ul>
     *   <li>ALL → 全量可检查账号 (默认 UNVERIFIED+VERIFIED+FAILED, 排除 DISABLED)</li>
     *   <li>SPECIFY → 按 ID 批量查 (静默忽略已删)</li>
     *   <li>LABEL → 按账号标签取账号 (OR 语义; 标签下账号已删 → listByIds 静默忽略, 宽容)</li>
     *   <li>EXPIRING_WITHIN → 全量可检查账号中 {@code password_expire_time} 未来 N 天内 (含已过期),
     *       永不过期 (NULL) 排除; 基于最近一次 getExpireTime 快照. 仅 resetExpiry 延期 op 合法
     *       (创建时 Service 层已校验)</li>
     *   <li>SERVICE_REFERENCED → 实时重算「当前被服务引用账号」({@code listServiceReferenced}),
     *       不经过 listAllCheckable → 不排除 DISABLED 主机账号 (D3). 仅 checkSsh op 合法</li>
     * </ul>
     */
    public List<HostAccount> resolveAccountTargets(TargetFilter filter) {
        if (filter == null) {
            return List.of();
        }
        return switch (filter.mode()) {
            case ALL -> accountService.listAllCheckable(null);
            case SPECIFY -> accountService.listByIds(filter.ids());
            case LABEL -> accountService.listByIds(accountService.listAccountIdsByLabelIds(filter.labelIds()));
            case EXPIRING_WITHIN -> resolveExpiringAccounts(filter.expireWithinDays());
            case SERVICE_REFERENCED -> accountService.listServiceReferenced();
        };
    }

    /**
     * 主机类 op (collectHostInfo) 目标解析.
     * <ul>
     *   <li>ALL → 需要采集的主机 (UNVERIFIED+FAILED, 排除 DISABLED)</li>
     *   <li>SPECIFY → 按 ID 批量查 (静默忽略已删)</li>
     *   <li>LABEL → 按主机标签取主机 (OR 语义; 标签下主机已删 → listByIds 静默忽略, 宽容)</li>
     * </ul>
     * EXPIRING_WITHIN / SERVICE_REFERENCED 仅账号类 op 合法, 创建调度时已由 Service 层校验拦截;
     * 此处防御性返回空集.
     */
    public List<Host> resolveHostTargets(TargetFilter filter) {
        if (filter == null) {
            return List.of();
        }
        return switch (filter.mode()) {
            case ALL -> hostService.listAllNeedingCollection(false);
            case SPECIFY -> hostService.listByIds(filter.ids());
            case LABEL -> hostService.listByIds(hostService.listHostIdsByLabelIds(filter.labelIds()));
            case EXPIRING_WITHIN, SERVICE_REFERENCED -> List.of();
        };
    }

    /**
     * 临期账号解析: 快过期 (含已过期) 的账号列表.
     * <p>
     * 判定 (杨总定稿): {@code password_expire_time != NULL && <= now + days}.
     * 不特判 expire_pending (刚延期未刷新快照可能重复命中, chage -d 幂等无害).
     */
    private List<HostAccount> resolveExpiringAccounts(int days) {
        Instant deadline = Instant.now().plus(Duration.ofDays(days));
        return accountService.listAllCheckable(null).stream()
                .filter(a -> a.getPasswordExpireTime() != null)
                .filter(a -> !a.getPasswordExpireTime().isAfter(deadline))
                .toList();
    }
}
