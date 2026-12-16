package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IAccountExpireTimeOutcomeService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * getExpireTime Operation 结果处理器.
 * <p>
 * 把单台账号 getExpireTime 结果统一通过 {@link IAccountExpireTimeOutcomeService} 落库,
 * 同步 (Service.queryExpireTime*) 和异步 (GenericTaskWorker) 两条路径都会经过本 Handler,
 * 因此 {@code host_account.password_expire_*} 与 {@code host_account_check_log}
 * 写入副作用完全一致.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GetExpireTimeResultHandler implements ResultHandler<GetExpireTimeConfig> {

    private final IHostAccountService accountService;
    private final IAccountExpireTimeOutcomeService outcomeService;

    @Override
    public void onSuccess(TaskOutcome outcome, GetExpireTimeConfig config) {
        TaskResult r = outcome.result();
        // data map 没有 expireTime key 时 (never 路径), r.data("expireTime") 返回 null
        Instant expireTime = r.data("expireTime");
        Object neverObj = r.data("neverExpire");
        boolean neverExpire = Boolean.TRUE.equals(neverObj);
        writeExpireOutcome(r.identity(), expireTime, neverExpire, null, null);
    }

    @Override
    public void onFailure(TaskOutcome outcome, GetExpireTimeConfig config) {
        TaskResult r = outcome.result();
        FailureCategory cat = r.category().orElse(FailureCategory.UNKNOWN);
        writeExpireOutcome(r.identity(), null, false, r.failureReason(), cat);
    }

    /**
     * best-effort 写回. 失败仅 warn 不抛 (Pipeline 端的 dispatchResult 会兜底再 catch 一次,
     * 此处仍写 warn 是为了日志可定位).
     *
     * @param identity    目标主机账号
     * @param expireTime  成功时填, 失败时 null
     * @param neverExpire 成功时填 (true=永不过期), 失败时 false
     * @param message     失败时填, 成功时 null
     * @param cat         失败时填, 成功时 null
     */
    private void writeExpireOutcome(HostIdentity identity,
                                    Instant expireTime, boolean neverExpire,
                                    String message, FailureCategory cat) {
        try {
            HostAccount acc = accountService.getByIpAndUsername(identity.ip(), identity.user());
            if (acc == null) {
                log.warn("[getExpireTime] ResultHandler 反查账号失败: {}", identity);
                return;
            }
            if (message != null) {
                // 失败路径
                outcomeService.recordFailure(acc, message, cat);
            } else {
                // 成功路径
                outcomeService.persist(acc, expireTime, neverExpire);
            }
        } catch (Exception we) {
            log.warn("[getExpireTime] ResultHandler 写回 password_expire_* / check_log 失败: {}",
                    identity, we);
        }
    }
}