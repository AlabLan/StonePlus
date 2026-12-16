package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IAccountExpireTimeOutcomeService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link GetExpireTimeResultHandler} 单元测试 (mock outcome + account service).
 * <p>
 * 覆盖矩阵:
 * <ul>
 *   <li>onSuccess + future date → persist(acc, expireTime, false)</li>
 *   <li>onSuccess + never → persist(acc, null, true)</li>
 *   <li>onSuccess + past date → persist(acc, pastTime, false)</li>
 *   <li>onFailure → recordFailure(acc, reason, category)</li>
 *   <li>反查账号失败 (找不到) → 仅 warn, 不抛 (best-effort)</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class GetExpireTimeResultHandlerTest {

    @Mock IHostAccountService accountService;
    @Mock IAccountExpireTimeOutcomeService outcomeService;

    @InjectMocks GetExpireTimeResultHandler handler;

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "root", 22);

    private HostAccount stubAccount() {
        HostAccount acc = new HostAccount();
        acc.setId("acc-1");
        acc.setIp("10.0.0.1");
        acc.setUsername("root");
        acc.setAccountType(AccountType.ROOT);
        return acc;
    }

    private TaskOutcome successOutcome(Instant expireTime, boolean neverExpire) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("neverExpire", neverExpire);
        if (expireTime != null) {
            data.put("expireTime", expireTime);
        }
        TaskResult result = TaskResult.success(IDENTITY, data, "acc-1");
        return new TaskOutcome(result, Instant.now(), Instant.now().plusMillis(100));
    }

    private TaskOutcome failureOutcome(String reason, FailureCategory cat) {
        TaskResult result = TaskResult.fail(IDENTITY, reason, cat, "acc-1");
        return new TaskOutcome(result, Instant.now(), Instant.now().plusMillis(100));
    }

    @Test
    @DisplayName("onSuccess + future date → outcomeService.persist(acc, expireTime, false)")
    void onSuccess_futureDate_persist() {
        HostAccount acc = stubAccount();
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(acc);

        Instant future = Instant.parse("2099-12-31T00:00:00Z");
        handler.onSuccess(successOutcome(future, false), new GetExpireTimeConfig());

        verify(outcomeService).persist(acc, future, false);
    }

    @Test
    @DisplayName("onSuccess + never → outcomeService.persist(acc, null, true)")
    void onSuccess_never_persistNullExpireTime() {
        HostAccount acc = stubAccount();
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(acc);

        handler.onSuccess(successOutcome(null, true), new GetExpireTimeConfig());

        verify(outcomeService).persist(acc, null, true);
    }

    @Test
    @DisplayName("onSuccess + past date → outcomeService.persist(acc, pastTime, false) — 仍按过期时间落库")
    void onSuccess_pastDate_persistPastTime() {
        HostAccount acc = stubAccount();
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(acc);

        Instant past = Instant.parse("1970-01-01T00:00:00Z");
        handler.onSuccess(successOutcome(past, false), new GetExpireTimeConfig());

        // past-date 也算 success — ResultHandler 拿到真实 expire_time 就落库
        verify(outcomeService).persist(acc, past, false);
    }

    @Test
    @DisplayName("onFailure → outcomeService.recordFailure(acc, reason, category)")
    void onFailure_recordFailure() {
        HostAccount acc = stubAccount();
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(acc);

        handler.onFailure(failureOutcome("auth failed", FailureCategory.AUTH_FAIL),
                new GetExpireTimeConfig());

        verify(outcomeService).recordFailure(acc, "auth failed", FailureCategory.AUTH_FAIL);
        verify(outcomeService, never()).persist(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("反查账号失败 (getByIpAndUsername 返回 null) → 仅 warn, 不抛")
    void accountNotFound_warnNotThrow() {
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(null);

        // 不应抛异常
        handler.onSuccess(successOutcome(Instant.parse("2099-12-31T00:00:00Z"), false),
                new GetExpireTimeConfig());
        handler.onFailure(failureOutcome("boom", FailureCategory.UNKNOWN),
                new GetExpireTimeConfig());

        verify(outcomeService, never()).persist(any(), any(), anyBoolean());
        verify(outcomeService, never()).recordFailure(any(), any(), any());
    }

    @Test
    @DisplayName("outcomeService.persist 自己抛异常 → ResultHandler 不外抛 (best-effort)")
    void outcomeServiceThrows_swallowsException() {
        HostAccount acc = stubAccount();
        when(accountService.getByIpAndUsername("10.0.0.1", "root")).thenReturn(acc);
        org.mockito.Mockito.doThrow(new RuntimeException("DB down"))
                .when(outcomeService).persist(any(), any(), anyBoolean());

        // 不应抛
        handler.onSuccess(successOutcome(Instant.parse("2099-12-31T00:00:00Z"), false),
                new GetExpireTimeConfig());
    }
}