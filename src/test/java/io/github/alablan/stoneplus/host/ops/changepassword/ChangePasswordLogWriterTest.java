package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import io.github.alablan.stoneplus.host.entity.ChangePasswordSource;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.Task;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * changePassword 日志写入器单元测试 (SPEC §2.3 / D17).
 * <p>
 * 最关键的一条: <b>失败与矛盾态的行也必须带 new_password_cipher</b> —— STATE_UNKNOWN
 * (命令报成功但 shadow 指纹未变) 时主机上可能已经改了, 那行日志是唯一能找回新密码的地方.
 * 顺手锁住"两列密文只进库不外泄"的取值口径 (VO 层还有第二道闸).
 */
@ExtendWith(MockitoExtension.class)
class ChangePasswordLogWriterTest {

    private static final String ACCOUNT_ID = "acc-1";
    private static final String NEW_CIPHER = "CIPHER-NEW";
    private static final String OLD_CIPHER = "CIPHER-OLD";
    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "opsuser", 22);
    private static final Instant BEFORE_EXPIRE = Instant.parse("2026-10-01T00:00:00Z");

    @Mock
    private IChangePasswordLogService logService;

    @InjectMocks
    private ChangePasswordLogWriter writer;

    @Test
    void success_writesStrongEvidenceRow() {
        Map<String, Object> data = Map.of(
                ChangePasswordOperation.ChangePasswordTask.DATA_STRATEGY, "CHPASSWD",
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_CHANGED, true,
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_VERIFIED, true,
                ChangePasswordOperation.ChangePasswordTask.DATA_NEVER_EXPIRE, false,
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_TIME,
                Instant.parse("2027-01-01T00:00:00Z"),
                "executorAccountId", "exec-1",
                "executorType", "ROOT");

        writer.write(task(), List.of(outcome(TaskResult.success(IDENTITY, data, ACCOUNT_ID))), config());

        ChangePasswordLog row = capture();
        assertThat(row.getTaskId()).isEqualTo("task-1");
        assertThat(row.getAccountId()).isEqualTo(ACCOUNT_ID);
        assertThat(row.getIp()).isEqualTo("10.0.0.1");
        assertThat(row.getPort()).isEqualTo(22);
        // username 是<b>目标</b>账号名, 不是执行账号名 (executor 另有一列)
        assertThat(row.getUsername()).isEqualTo("root");
        assertThat(row.getOperator()).isEqualTo("tester");
        assertThat(row.getExecutorAccountId()).isEqualTo("exec-1");
        assertThat(row.getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(row.getCategory()).isNull();
        assertThat(row.getVerified()).isTrue();
        assertThat(row.getCiphertextSynced()).isTrue();
        assertThat(row.getBeforeExpireTime()).isEqualTo(BEFORE_EXPIRE);
        assertThat(row.getAfterExpireTime()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(row.getOldPasswordCipher()).isEqualTo(OLD_CIPHER);
        assertThat(row.getNewPasswordCipher()).isEqualTo(NEW_CIPHER);
    }

    @Test
    void weakEvidenceSuccess_verifiedFalse() {
        Map<String, Object> data = Map.of(
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_FINGERPRINT, "unavailable",
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_VERIFIED, false);

        writer.write(task(), List.of(outcome(TaskResult.success(IDENTITY, data, ACCOUNT_ID))), config());

        ChangePasswordLog row = capture();
        assertThat(row.getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(row.getVerified()).isFalse();          // 指纹不可得 = 弱证据
        assertThat(row.getCiphertextSynced()).isTrue();
    }

    @Test
    void stateUnknown_stillCarriesNewCipher_forRecovery() {
        // 这是本表的"防假失败丢密码"不变量: 平台认为没改成, 主机上可能已经改了 ——
        // 新密码密文必须留在这一行, 否则新密码永久丢失
        TaskResult result = TaskResult.fail(IDENTITY,
                "chpasswd 报成功但 /etc/shadow 指纹未变化", Map.of(), FailureCategory.STATE_UNKNOWN, ACCOUNT_ID);

        writer.write(task(), List.of(outcome(result)), config());

        ChangePasswordLog row = capture();
        assertThat(row.getResult()).isEqualTo(CheckResult.FAILED);
        assertThat(row.getCategory()).isEqualTo(FailureCategory.STATE_UNKNOWN);
        assertThat(row.getVerified()).isFalse();
        assertThat(row.getCiphertextSynced()).isFalse();
        assertThat(row.getNewPasswordCipher()).isEqualTo(NEW_CIPHER);
        assertThat(row.getMessage()).contains("指纹未变化");
    }

    @Test
    void failureWithNoData_fallsBackToResolvedExecutor() {
        // 快速失败 / Pipeline 异常路径的 outcome 没有 executorAccountId, 应退回 resolve 阶段选定的主 executor
        TaskResult result = TaskResult.fail(IDENTITY, "无可用特权账号",
                FailureCategory.NO_PRIVILEGED_ACCOUNT, ACCOUNT_ID);

        writer.write(task(), List.of(outcome(result)), config());

        ChangePasswordLog row = capture();
        assertThat(row.getExecutorAccountId()).isEqualTo("exec-1");
        assertThat(row.getExecutorType()).isEqualTo("ROOT");
        assertThat(row.getResult()).isEqualTo(CheckResult.FAILED);
    }

    @Test
    void outcomeWithoutTargetId_isSkippedNotSilentlyGuessed() {
        writer.write(task(), List.of(outcome(TaskResult.success(IDENTITY, Map.of(), null))), config());

        verify(logService, org.mockito.Mockito.never())
                .recordHostChange(org.mockito.ArgumentMatchers.any());
    }

    // ============== helpers ==============

    private ChangePasswordLog capture() {
        ArgumentCaptor<ChangePasswordLog> captor = ArgumentCaptor.forClass(ChangePasswordLog.class);
        verify(logService).recordHostChange(captor.capture());
        return captor.getValue();
    }

    private static TaskOutcome outcome(TaskResult result) {
        Instant now = Instant.now();
        return new TaskOutcome(result, now, now);
    }

    private static Task task() {
        Task t = new Task();
        t.setId("task-1");
        t.setOpName("changePassword");
        t.setOperator("tester");
        return t;
    }

    private static ChangePasswordConfig config() {
        ChangePasswordConfig c = new ChangePasswordConfig();
        c.setAccountIds(List.of(ACCOUNT_ID));
        c.setNewPasswordCipherByAccountId(Map.of(ACCOUNT_ID, NEW_CIPHER));
        c.setTargetInfoByAccountId(Map.of(ACCOUNT_ID, new TargetInfo(
                "root", AccountType.ROOT, "exec-1",
                List.of(), OLD_CIPHER, BEFORE_EXPIRE, false)));
        return c;
    }
}
