package io.github.alablan.stoneplus.host.ops.checkssh;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.ICheckSshOutcomeService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * checkSsh Operation 结果处理器.
 * <p>
 * 把单台账号 check 结果统一通过 {@link ICheckSshOutcomeService#persist} 落库,
 * 同步 (Service.checkBatch) 和异步 (GenericTaskWorker) 两条路径都会经过本 Handler,
 * 因此 {@code host_account.last_check_*} 与 {@code host_account_check_log}
 * 写入副作用完全一致.
 * <p>
 * 成功路径 category=null → DB 列 = NULL (语义: 无分类).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckSshResultHandler implements ResultHandler<CheckSshConfig> {

    private final IHostAccountService accountService;
    private final ICheckSshOutcomeService outcomeService;

    @Override
    public void onSuccess(TaskOutcome outcome, CheckSshConfig config) {
        // 成功: category = null, message = null
        writeCheckOutcome(outcome.result().identity(), true, null, null);
    }

    @Override
    public void onFailure(TaskOutcome outcome, CheckSshConfig config) {
        FailureCategory cat = outcome.result().category().orElse(FailureCategory.UNKNOWN);
        // 防御性守卫 (Pipeline dispatchResult 已有同款拦截): 未轮到执行的目标不写 last_check_*,
        // 否则账号会被打上"假失败"标记. 真实网络失败 (TCP 预检 CONNECT_TIMEOUT/NETWORK_ERROR) 照写.
        if (cat == FailureCategory.NOT_EXECUTED) {
            log.info("[checkSsh] NOT_EXECUTED, 跳过 last_check_* 写回: {}",
                    outcome.result().identity());
            return;
        }
        writeCheckOutcome(outcome.result().identity(), false, outcome.result().failureReason(), cat);
    }

    /**
     * best-effort 写回. 失败仅 warn 不抛 (Pipeline 端的 dispatchResult 会兜底再 catch 一次,
     * 此处仍写 warn 是为了日志可定位).
     */
    private void writeCheckOutcome(HostIdentity identity, boolean ok, String message, FailureCategory cat) {
        try {
            HostAccount acc = accountService.getByIpAndUsername(identity.ip(), identity.user());
            outcomeService.persist(acc, ok, message, cat);
        } catch (Exception we) {
            log.warn("[checkSsh] ResultHandler 写回 last_check_* / check_log 失败: {}", identity, we);
        }
    }
}