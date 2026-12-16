package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.ResetExpiryLog;
import io.github.alablan.stoneplus.host.mapper.ResetExpiryLogMapper;
import io.github.alablan.stoneplus.host.service.IResetExpiryLogService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * reset_expiry_log 业务实现.
 * <p>
 * 不变量维护:
 * <ul>
 *     <li>{@code before_never_expire=true} ⇒ {@code before_expire_time} 必须 NULL</li>
 *     <li>{@code after_never_expire=true} ⇒ {@code after_expire_time} 必须 NULL</li>
 * </ul>
 * 不符合时打 warn 并强制规整 (never=true 但 expire_time 非 NULL → 把 expire_time 置 NULL).
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ResetExpiryLogServiceImpl
        extends ServiceImpl<ResetExpiryLogMapper, ResetExpiryLog>
        implements IResetExpiryLogService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordSuccess(String accountId, String executorAccountId, String strategy,
                              Instant beforeExpireTime, boolean beforeNeverExpire,
                              Instant afterExpireTime, boolean afterNeverExpire) {
        ResetExpiryLog log = new ResetExpiryLog();
        log.setAccountId(accountId);
        log.setExecutorAccountId(executorAccountId);
        log.setResult(io.github.alablan.stoneplus.host.entity.CheckResult.SUCCESS);
        log.setStrategy(strategy);
        // before 字段: never=true ⇒ expire_time 必须 NULL
        log.setBeforeNeverExpire(beforeNeverExpire);
        log.setBeforeExpireTime(beforeNeverExpire ? null : beforeExpireTime);
        // after 字段: 同连接 chage -l 回查值 (回查失败时调用方传 NULL/false, 同样满足不变量)
        log.setAfterNeverExpire(afterNeverExpire);
        log.setAfterExpireTime(afterNeverExpire ? null : afterExpireTime);
        save(log);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordFailure(String accountId, String executorAccountId,
                              FailureCategory category, String message) {
        ResetExpiryLog log = new ResetExpiryLog();
        log.setAccountId(accountId);
        log.setExecutorAccountId(executorAccountId);
        log.setResult(io.github.alablan.stoneplus.host.entity.CheckResult.FAILED);
        log.setCategory(category != null ? category : FailureCategory.UNKNOWN);
        log.setStrategy(null);
        // 失败路径: before 快照由调用方传 (它已经在写库前查了 host_account 状态), 这里暂留 NULL
        // — 调用方如果想保存 before 快照, 可以扩展 recordFailure 重载; 当前实现简化掉,
        //   ResultHandler 后续如有需要再扩展.
        // 失败路径下 after 永远 NULL + false
        log.setAfterNeverExpire(false);
        log.setAfterExpireTime(null);
        log.setMessage(message);
        save(log);
    }

    @Override
    public PageResult<ResetExpiryLog> pageByAccount(String accountId, int current, int size,
                                                    Instant dateFrom, Instant dateTo) {
        // 防御性参数边界, 与 IAccountHistoryService.pageByAccountAndType 对齐
        if (current <= 0) current = 1;
        if (size <= 0) size = 20;
        if (size > 200) size = 200;
        Page<ResetExpiryLog> page = new Page<>(current, size);
        return PageResult.of(baseMapper.selectPageByAccount(page, accountId, dateFrom, dateTo));
    }
}