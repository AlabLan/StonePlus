package io.github.alablan.stoneplus.host.ops.resetexpiry;

import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IResetExpiryLogService;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * resetExpiry Operation 结果处理器.
 * <p>
 * 成功路径:
 * <ol>
 *   <li>写 {@code reset_expiry_log} (before 快照 + after 回查值 + 成功结果 + strategy)</li>
 *   <li>设 {@code password_expire_pending = true} (标记过期时间待重查)</li>
 *   <li>fan-out 一次 getExpireTime 任务: 写回 {@code host_account.password_expire_time} +
 *       {@code host_account_check_log} (type=EXPIRE_QUERY) + 清 pending (职责分离: resetExpiry
 *       只负责改日期, host_account 状态的权威更新仍走 getExpireTime 链路)</li>
 * </ol>
 * <p>
 * 失败路径: 写 {@code reset_expiry_log} (失败结果 + category + message), 不改 account 状态.
 * <p>
 * <strong>after_expire_time 来源</strong>:resetExpiry 任务本身在 chage -d / chpasswd 成功后,
 * 用<em>同一连接</em>回查一次 {@code chage -l <user>}, 最新过期时间带在 TaskResult.data 里
 * ({@code expireTime} / {@code neverExpire} 键), 本 Handler 直接随 recordSuccess 落库.
 * 回查失败时 data 无 after 键, 本 Handler 写 NULL/false — 该条记录保持"待回填"语义,
 * 实际值仍由 fan-out getExpireTime 写入的 EXPIRE_QUERY 日志 + host_account.password_expire_time 体现.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ResetExpiryResultHandler implements ResultHandler<ResetExpiryConfig> {

    private final IHostAccountService accountService;
    private final IAccountOperationService accountOp;
    private final IResetExpiryLogService resetExpiryLogService;

    /**
     * 循环依赖: AccountOperationServiceImpl → ResetExpiryOperation → ResetExpiryResultHandler
     * → IAccountOperationService. 通过 {@code @Lazy} 打破.
     */
    public ResetExpiryResultHandler(IHostAccountService accountService,
                                    @Lazy IAccountOperationService accountOp,
                                    IResetExpiryLogService resetExpiryLogService) {
        this.accountService = accountService;
        this.accountOp = accountOp;
        this.resetExpiryLogService = resetExpiryLogService;
    }

    @Override
    public void onSuccess(TaskOutcome outcome, ResetExpiryConfig config) {
        TaskResult r = outcome.result();
        String targetAccountId = r.targetId();
        if (targetAccountId == null) {
            log.warn("[resetExpiry] onSuccess 但 targetId 为空, 跳过写回: {}", r.identity());
            return;
        }

        // 1) 写 reset_expiry_log (SUCCESS 路径)
        try {
            writeSuccessLog(targetAccountId, r, config);
        } catch (Exception e) {
            // handler 异常隔离, 不影响主流程 (pending + fan-out 仍执行)
            log.warn("[resetExpiry] 写 reset_expiry_log 失败: accountId={}", targetAccountId, e);
        }

        // 2) 设 pending (标记过期时间待重查)
        accountService.setExpirePending(targetAccountId, true);
        log.info("[resetExpiry] 延期成功, 设 pending=true: accountId={}", targetAccountId);

        // 3) fan-out getExpireTime 任务 (异步获取精确新过期时间)
        accountOp.submitExpire(List.of(targetAccountId), null, null, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME);
        log.debug("[resetExpiry] fan-out getExpireTime: accountId={}", targetAccountId);
    }

    @Override
    public void onFailure(TaskOutcome outcome, ResetExpiryConfig config) {
        TaskResult r = outcome.result();
        String targetAccountId = r.targetId();
        if (targetAccountId == null) {
            log.warn("[resetExpiry] onFailure 但 targetId 为空, 跳过: {}", r.identity());
            return;
        }

        // 写 reset_expiry_log (FAILED 路径)
        try {
            resetExpiryLogService.recordFailure(
                    targetAccountId,
                    extractExecutorAccountId(config),
                    r.category().orElse(null),
                    r.failureReason()
            );
        } catch (Exception e) {
            log.warn("[resetExpiry] 写 reset_expiry_log 失败: accountId={}", targetAccountId, e);
        }

        // 失败路径: 仅记录日志, 不改 account 状态 (与 checkSsh 一致)
        log.info("[resetExpiry] 延期失败: accountId={}, category={}, reason={}",
                targetAccountId, r.category().orElse(null), r.failureReason());
    }

    /**
     * 构造成功记录写入 reset_expiry_log.
     * <p>
     * before 快照从 host_account 当前状态读 (此时 setExpirePending 还没执行, pending 仍是原值);
     * after 值来自 TaskResult.data — resetExpiry 任务同一连接内 chage -l 回查的最新过期时间
     * (回查失败时 data 无键, 此处取到 null/false).
     * <p>
     * executor 以<b>实际执行</b>为准 (2026-09-11): 凭据降级成功时 data.executorAccountId 是
     * 备用 executor 的 ID (Operation.executeAs → buildResultData 填实际登录账号, SPEC §5.2),
     * config 里的是 Resolver 选定的主 executor — 直接取 config 会把降级成功的账记到没登录成功
     * 的主 executor 头上. data 缺键 (防御, 正常路径不发生) 时退回 config.
     */
    private void writeSuccessLog(String targetAccountId, TaskResult r, ResetExpiryConfig config) {
        Instant beforeExpireTime = accountService.getPasswordExpireTimeSnapshot(targetAccountId);
        boolean beforeNeverExpire = accountService.isNeverExpire(targetAccountId);
        String strategy = (String) r.data().get("strategy");
        String executorAccountId = r.data("executorAccountId");
        if (executorAccountId == null) {
            executorAccountId = extractExecutorAccountId(config);
        }
        // after: 同一连接 chage -l 回查值; data 无 expireTime 键时 (never 路径) r.data 返回 null
        Instant afterExpireTime = r.data("expireTime");
        boolean afterNeverExpire = Boolean.TRUE.equals(r.data("neverExpire"));

        resetExpiryLogService.recordSuccess(
                targetAccountId,
                executorAccountId,
                strategy,
                beforeExpireTime,
                beforeNeverExpire,
                afterExpireTime,
                afterNeverExpire
        );
    }

    /**
     * 从 config 抽 executorAccountId (失败路径下可能是 NULL,  表示快速失败未执行).
     */
    private static String extractExecutorAccountId(ResetExpiryConfig config) {
        if (config == null || config.getTargetInfoByOperatorKey() == null) return null;
        // config 内只有一份 TargetInfo map (resetExpiry 每个 SSH 任务一个 target),
        // 取任意一个 targetInfo 的 executorAccountId 即可
        TargetInfo any = config.getTargetInfoByOperatorKey().values().stream().findFirst().orElse(null);
        return any != null ? any.executorAccountId() : null;
    }
}