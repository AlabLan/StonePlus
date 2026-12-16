package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IAccountExpireTimeOutcomeService;
import io.github.alablan.stoneplus.host.service.IAccountHistoryService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * {@link IAccountExpireTimeOutcomeService} 实现.
 * <p>
 * 调用顺序:
 * <ul>
 *   <li>成功: {@code updatePasswordExpireTime} → {@code clearExpirePending} → {@code historyService.recordExpireQuery}
 *       (同一事务, 任一失败回滚)</li>
 *   <li>失败: 仅 {@code historyService.recordExpireQuery} (不动 password_expire_time 与 pending,
 *       保留前次值供前端展示, 下次重试时仍能拿到 pending 状态)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class AccountExpireTimeOutcomeServiceImpl implements IAccountExpireTimeOutcomeService {

    private final IHostAccountService accountService;
    private final IAccountHistoryService historyService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persist(HostAccount acc, Instant expireTime, boolean neverExpire) {
        // 1. host_account.password_expire_time (never 时传 null, 不写时间)
        if (expireTime != null) {
            accountService.updatePasswordExpireTime(acc.getId(), expireTime);
        }
        // 2. 无论 expireTime 是否为 null, 都清 pending (语义: 已确认, 待重试标记清除)
        accountService.clearExpirePending(acc.getId());

        // 3. host_account_check_log (check_type=EXPIRE_QUERY, result=SUCCESS, expire_time=值/null, category=null)
        historyService.recordExpireQuery(
                acc.getId(),
                /* success */ true,
                /* expireTime */ expireTime,
                /* message */ null,
                /* categoryCode */ null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordFailure(HostAccount acc, String message, FailureCategory cat) {
        // 失败路径不动 password_expire_*, 仅写 log (result=FAILED, category=cat, expire_time=null)
        String categoryCode = cat == null ? null : cat.name();
        historyService.recordExpireQuery(
                acc.getId(),
                /* success */ false,
                /* expireTime */ null,
                /* message */ message,
                /* categoryCode */ categoryCode);
    }
}