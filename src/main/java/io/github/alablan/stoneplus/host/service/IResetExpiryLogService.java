package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.ResetExpiryLog;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.time.Instant;

/**
 * 账号密码延期历史服务 - 查写 {@code reset_expiry_log}.
 * <p>
 * 由 {@code ResetExpiryResultHandler.onSuccess / onFailure} 调用,
 * 每次延期操作写一条独立记录 (含成功路径 + 失败路径).
 *
 * @author Yanglf
 * @see io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryResultHandler
 */
public interface IResetExpiryLogService {

    /**
     * 记录延期成功.
     * <p>
     * 调用方 (ResultHandler) 必须在写库前从 {@code host_account} 快照 before_expire_time +
     * before_never_expire (查表 {@code IHostAccountService.getPasswordExpireTimeSnapshot /
     * isNeverExpire}).
     * <p>
     * after 值来自 resetExpiry 任务同一连接内的 {@code chage -l} 回查
     * ({@code ResetExpiryTask} 成功后执行, 结果带在 TaskResult.data 里) —
     * 回查失败时调用方传 NULL / false.
     *
     * @param accountId          目标账号 ID
     * @param executorAccountId  执行账号 ID (SSH 上去干活的那个;可能 NULL 表示快速失败,
     *                           但成功路径下通常不为 NULL)
     * @param strategy           {@code CHAGE_D} / {@code CHPASSWD}
     * @param beforeExpireTime   延期前过期时间 (可能 NULL)
     * @param beforeNeverExpire  延期前是否永不过期
     * @param afterExpireTime    延期后过期时间 (同连接 chage -l 回查, 失败时为 NULL)
     * @param afterNeverExpire   延期后是否永不过期 (回查失败时为 false)
     */
    void recordSuccess(String accountId, String executorAccountId, String strategy,
                       Instant beforeExpireTime, boolean beforeNeverExpire,
                       Instant afterExpireTime, boolean afterNeverExpire);

    /**
     * 记录延期失败.
     * <p>
     * after_expire_time 永远 NULL (失败路径下没有"延期后"状态).
     * after_never_expire 永远 false (失败 = 状态未变更).
     *
     * @param accountId         目标账号 ID
     * @param executorAccountId 执行账号 ID (SSH 未建立时为 NULL)
     * @param category          失败分类 (可为 null 表示 UNKNOWN)
     * @param message           错误信息
     */
    void recordFailure(String accountId, String executorAccountId,
                       FailureCategory category, String message);

    /**
     * 按 (accountId) 分页查询 (倒序, 不分 type — 本表只有 resetExpiry 一个 type).
     * <p>
     * 配合 MyBatis-Plus IPage 完成 count + 翻页.
     * dateFrom / dateTo 按 create_time 半开区间过滤 (null = 不限制, 对齐 login-logs 口径).
     * <p>
     * 防御性参数边界:current<=0 → 1, size<=0 → 20, size>200 → 200.
     */
    PageResult<ResetExpiryLog> pageByAccount(String accountId, int current, int size,
                                             Instant dateFrom, Instant dateTo);
}