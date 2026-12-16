package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * changePassword ResultHandler 单元测试 (SPEC §2.2).
 * <p>
 * 锁定两条: ① 成功路径写 {@code host_account} 时把"过期时间是否回查成功"如实透传
 * (决定走"写值+清 pending"还是"不动+置 pending") ② 失败 / 矛盾态<b>什么都不动</b> ——
 * STATE_UNKNOWN 既不记成功也不记失败, 只留日志表等人工核实.
 */
@ExtendWith(MockitoExtension.class)
class ChangePasswordResultHandlerTest {

    private static final String ACCOUNT_ID = "acc-1";
    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "opsuser", 22);
    private static final String CIPHER = "CIPHER-NEW";

    @Mock
    private IHostAccountService accountService;

    @InjectMocks
    private ChangePasswordResultHandler handler;

    @Test
    void onSuccess_expireVerified_passesExpireTimeAndVerifiedFlag() {
        Instant expireTime = Instant.parse("2027-01-01T00:00:00Z");
        Map<String, Object> data = Map.of(
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_CHANGED, true,
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_VERIFIED, true,
                ChangePasswordOperation.ChangePasswordTask.DATA_NEVER_EXPIRE, false,
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_TIME, expireTime);
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.success(IDENTITY, data, ACCOUNT_ID), Instant.now(), Instant.now());

        handler.onSuccess(outcome, config());

        ArgumentCaptor<String> cipher = ArgumentCaptor.forClass(String.class);
        verify(accountService).applyHostChangePasswordSuccess(
                org.mockito.ArgumentMatchers.eq(ACCOUNT_ID),
                cipher.capture(),
                org.mockito.ArgumentMatchers.eq(expireTime),
                org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.eq(true));
        // 写库用的是 config 里那份密文 —— 明文不进 handler
        assertThat(cipher.getValue()).isEqualTo(CIPHER);
    }

    @Test
    void onSuccess_expireNotVerified_passesFlagFalse() {
        Map<String, Object> data = Map.of(
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_CHANGED, true,
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_VERIFIED, false);
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.success(IDENTITY, data, ACCOUNT_ID), Instant.now(), Instant.now());

        handler.onSuccess(outcome, config());

        verify(accountService).applyHostChangePasswordSuccess(
                org.mockito.ArgumentMatchers.eq(ACCOUNT_ID),
                org.mockito.ArgumentMatchers.eq(CIPHER),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.eq(false));
    }

    @Test
    void onSuccess_withoutTargetId_skipsWrite() {
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.success(IDENTITY, Map.of(), null), Instant.now(), Instant.now());

        handler.onSuccess(outcome, config());

        verify(accountService, never()).applyHostChangePasswordSuccess(any(), any(), any(), any(Boolean.class), any(Boolean.class));
    }

    @Test
    void onFailure_neverTouchesHostAccount() {
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.fail(IDENTITY, "shadow 指纹未变化", Map.of(), FailureCategory.STATE_UNKNOWN, ACCOUNT_ID),
                Instant.now(), Instant.now());

        handler.onFailure(outcome, config());

        verify(accountService, never()).applyHostChangePasswordSuccess(any(), any(), any(), any(Boolean.class), any(Boolean.class));
    }

    private static ChangePasswordConfig config() {
        ChangePasswordConfig c = new ChangePasswordConfig();
        c.setAccountIds(java.util.List.of(ACCOUNT_ID));
        c.setNewPasswordCipherByAccountId(Map.of(ACCOUNT_ID, CIPHER));
        c.setTargetInfoByAccountId(Map.of(ACCOUNT_ID, new TargetInfo(
                "root", AccountType.ROOT, "exec-1",
                java.util.List.of(), "CIPHER-OLD", null, false)));
        return c;
    }
}
