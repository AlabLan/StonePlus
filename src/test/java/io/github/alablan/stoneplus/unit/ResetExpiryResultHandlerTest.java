package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryResultHandler;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IResetExpiryLogService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;

/**
 * {@link ResetExpiryResultHandler} 单元测试 — 成功日志的 executor 归属语义.
 * <p>
 * 回归背景 (2026-09-11 评审缺陷): 凭据降级成功时, data.executorAccountId 是实际执行的
 * 备用 executor, config 里的是主 executor — Handler 必须以 data 为准 (SPEC §5.2).
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class ResetExpiryResultHandlerTest {

    private static final String TARGET_ACCOUNT_ID = "t1";
    private static final String PRIMARY_EXECUTOR_ID = "a_root";
    private static final String FALLBACK_EXECUTOR_ID = "a_sudo";

    @Mock IHostAccountService accountService;
    @Mock IAccountOperationService accountOp;
    @Mock IResetExpiryLogService resetExpiryLogService;

    @InjectMocks ResetExpiryResultHandler handler;

    @Captor ArgumentCaptor<String> executorIdCaptor;

    private ResetExpiryConfig config() {
        ResetExpiryConfig config = new ResetExpiryConfig();
        config.setTargetInfoByOperatorKey(Map.of(
                "root@10.0.0.1:22",
                new TargetInfo(TARGET_ACCOUNT_ID, "app_user", "h1", AccountType.ROOT,
                        PRIMARY_EXECUTOR_ID, List.of(
                        new FallbackExecutor("srv_app", AccountType.SUDO_NOPASS, FALLBACK_EXECUTOR_ID)))));
        return config;
    }

    /** TaskResult: identity = 目标账号, data 携带实际执行的 executorAccountId. */
    private TaskOutcome outcome(boolean viaFallback) {
        HostIdentity identity = new HostIdentity("10.0.0.1", "app_user", 22);
        Map<String, Object> data = new HashMap<>();
        data.put("strategy", "CHAGE_D");
        data.put("executorAccountId", viaFallback ? FALLBACK_EXECUTOR_ID : PRIMARY_EXECUTOR_ID);
        data.put("executorType", (viaFallback ? AccountType.SUDO_NOPASS : AccountType.ROOT).name());
        return new TaskOutcome(TaskResult.success(identity, data, TARGET_ACCOUNT_ID),
                Instant.now(), Instant.now());
    }

    @Test
    @DisplayName("主尝试成功: reset_expiry_log 记录主 executor (data 与 config 一致)")
    void primarySuccess_recordsPrimaryExecutor() {
        handler.onSuccess(outcome(false), config());
        verify(resetExpiryLogService).recordSuccess(anyString(), executorIdCaptor.capture(),
                anyString(), any(), anyBoolean(), any(), anyBoolean());
        assertThat(executorIdCaptor.getValue()).isEqualTo(PRIMARY_EXECUTOR_ID);
    }

    @Test
    @DisplayName("降级成功: reset_expiry_log 记录实际执行的备用 executor, 而非 config 里的主 executor")
    void fallbackSuccess_recordsActualExecutorNotPrimary() {
        handler.onSuccess(outcome(true), config());
        verify(resetExpiryLogService).recordSuccess(anyString(), executorIdCaptor.capture(),
                anyString(), any(), anyBoolean(), any(), anyBoolean());
        assertThat(executorIdCaptor.getValue()).isEqualTo(FALLBACK_EXECUTOR_ID);
    }
}
