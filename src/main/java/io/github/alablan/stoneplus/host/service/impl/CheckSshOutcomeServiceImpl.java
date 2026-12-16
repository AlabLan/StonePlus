package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.host.dto.operation.CheckLogEntry;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IAccountHistoryService;
import io.github.alablan.stoneplus.host.service.ICheckSshOutcomeService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ICheckSshOutcomeService} 实现.
 * <p>
 * 调用顺序: 先写 {@code last_check_*} (反映当前账号状态), 再写 history 行
 * (审计轨迹). 两步在同一事务, 失败回滚.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class CheckSshOutcomeServiceImpl implements ICheckSshOutcomeService {

    private final IHostAccountService accountService;
    private final IAccountHistoryService historyService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persist(HostAccount acc, boolean ok, String message, FailureCategory cat) {
        // 1. host_account.last_check_* —— 成功时 category 强制为 null (语义: 无分类)
        FailureCategory categoryForLastCheck = ok ? null : cat;
        accountService.recordCheckResult(acc.getId(), ok, categoryForLastCheck);

        // 2. host_account_check_log —— 失败时带 category name; password 快照取账号当前加密值,
        // 写入历史时附带当时使用的密码 (加密形态), 后续密码轮换也能看到对应时点的密码
        String categoryCode = cat == null ? null : cat.name();
        historyService.recordCheckSsh(new CheckLogEntry(
                acc.getId(),
                ok,
                message,
                categoryCode,
                acc.getPassword()));
    }
}