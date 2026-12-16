package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import io.github.alablan.stoneplus.host.entity.ChangePasswordSource;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

/**
 * changePassword 审计与回写集成测试 (SPEC_CHANGE_PASSWORD §2.2 / §2.3 / §2.5 / D11).
 * <p>
 * 覆盖三块:
 * <ol>
 *   <li><b>D18 黑洞修复</b>: 库内存储密码编辑 ({@code updatePassword}) 现在必定留下一行
 *       PLATFORM_STORED 日志 —— 这条路径此前<b>零审计记录</b></li>
 *   <li><b>过期时间三态</b>: 回查成功 / 回查失败 / never 三种组合各自写对
 *       (绝不落 "NULL + pending=false" 这个"已确认永不过期"组合)</li>
 *   <li><b>D11 不可重试</b> + 不可调度白名单</li>
 * </ol>
 */
class ChangePasswordLogIT extends IntegrationTestBase {

    @Autowired
    private IChangePasswordLogService changePasswordLogService;

    @Autowired
    private SshOperationRegistry registry;

    // ============== D18: 库内存储密码编辑的审计 ==============

    @Test
    void updatePassword_writesPlatformStoredAuditRow() {
        HostAccount acc = createAccount("10.10.10.1", "root", AccountType.ROOT);
        String oldCipher = acc.getPassword();

        accountService.updatePassword(acc.getId(), "BrandNewPwd!2345");

        var page = changePasswordLogService.pageByAccount(acc.getId(), 1, 20, null, null);
        assertThat(page.total()).isEqualTo(1);
        ChangePasswordLog row = page.records().getFirst();
        assertThat(row.getSource()).isEqualTo(ChangePasswordSource.PLATFORM_STORED);
        assertThat(row.getTaskId()).isNull();                 // 不经任务系统
        assertThat(row.getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(row.getStrategy()).isEqualTo("MANUAL_EDIT");
        assertThat(row.getCiphertextSynced()).isTrue();
        assertThat(row.getVerified()).isFalse();              // 不适用 (没有远端证据)
        assertThat(row.getCommandLog()).isNull();
        // 两列密文: 查询投影已排除 (API 一律不返回) —— 这正是要保住的安全属性
        assertThat(row.getOldPasswordCipher()).isNull();
        assertThat(row.getNewPasswordCipher()).isNull();

        // 绕过投影直读库, 确认真的存下来了 (老密文是"被覆盖前"那份, 新密文确实换了)
        var raw = jdbc.queryForMap(
                "SELECT old_password_cipher, new_password_cipher FROM change_password_log WHERE id = ?",
                row.getId());
        assertThat(raw.get("old_password_cipher")).isEqualTo(oldCipher);
        assertThat(raw.get("new_password_cipher")).isNotEqualTo(oldCipher);
        assertThat(credentialService.decrypt((String) raw.get("new_password_cipher")))
                .isEqualTo("BrandNewPwd!2345");
    }

    // ============== 过期时间三态 ==============

    @Test
    void applySuccess_expireVerified_writesValueAndClearsPending() {
        HostAccount acc = createAccount("10.10.10.2", "root", AccountType.ROOT);
        Instant expire = Instant.parse("2027-03-01T00:00:00Z");

        accountService.applyHostChangePasswordSuccess(
                acc.getId(), credentialService.encrypt("Xx1!Xx1!Xx1!"), expire, false, true);

        HostAccount after = accountService.getById(acc.getId());
        assertThat(after.getPasswordExpireTime()).isEqualTo(expire);
        assertThat(after.getPasswordExpirePending()).isFalse();
        // 改密成功 ≠ 登录验证通过: 最近校验三列清空 = 回到"待验证" (由 checkSsh 用新密码闭环)
        assertThat(after.getLastCheckResult()).isNull();
        assertThat(after.getLastCheckTime()).isNull();
        assertThat(after.getLastCheckCategory()).isNull();
    }

    @Test
    void applySuccess_expireNotVerified_keepsTimeAndSetsPending() {
        HostAccount acc = createAccount("10.10.10.3", "root", AccountType.ROOT);
        Instant original = Instant.parse("2026-12-01T00:00:00Z");
        accountService.updatePasswordExpireTime(acc.getId(), original);
        accountService.clearExpirePending(acc.getId());

        accountService.applyHostChangePasswordSuccess(
                acc.getId(), credentialService.encrypt("Xx1!Xx1!Xx1!"), null, false, false);

        HostAccount after = accountService.getById(acc.getId());
        // 回查失败: 时间原样不动 (传 null 会把它误清成"永不过期"), pending 置回待查
        assertThat(after.getPasswordExpireTime()).isEqualTo(original);
        assertThat(after.getPasswordExpirePending()).isTrue();
    }

    @Test
    void applySuccess_neverExpire_writesNullTimeAndClearsPending() {
        HostAccount acc = createAccount("10.10.10.4", "root", AccountType.ROOT);
        Instant original = Instant.parse("2026-12-01T00:00:00Z");
        accountService.updatePasswordExpireTime(acc.getId(), original);

        accountService.applyHostChangePasswordSuccess(
                acc.getId(), credentialService.encrypt("Xx1!Xx1!Xx1!"), null, true, true);

        HostAccount after = accountService.getById(acc.getId());
        // never: NULL + pending=false 是合法的"已确认永不过期"终态
        assertThat(after.getPasswordExpireTime()).isNull();
        assertThat(after.getPasswordExpirePending()).isFalse();
        assertThat(accountService.isNeverExpire(acc.getId())).isTrue();
    }

    // ============== 查询投影 ==============

    @Test
    void history_returnsBothSourcesAndExcludesCiphersOnDetailProjection() {
        HostAccount acc = createAccount("10.10.10.5", "root", AccountType.ROOT);
        // ① 主机侧改密行 (带命令日志)
        ChangePasswordLog hostRow = new ChangePasswordLog();
        hostRow.setAccountId(acc.getId());
        hostRow.setIp(acc.getIp());
        hostRow.setPort(22);
        hostRow.setUsername("root");
        hostRow.setOperator("tester");
        hostRow.setResult(CheckResult.SUCCESS);
        hostRow.setVerified(true);
        hostRow.setCiphertextSynced(true);
        hostRow.setOldPasswordCipher("OLD-CIPHER");
        hostRow.setNewPasswordCipher("NEW-CIPHER");
        hostRow.setCommandLog("[{\"command\":\"chpasswd\"}]");
        changePasswordLogService.recordHostChange(hostRow);
        // ② 库内编辑行
        changePasswordLogService.recordPlatformStored(
                acc.getId(), acc.getIp(), 22, acc.getUsername(),
                "tester", acc.getPassword(), credentialService.encrypt("Zz9!Zz9!Zz9!"));

        var page = changePasswordLogService.pageByAccount(acc.getId(), 1, 20, null, null);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.records()).extracting(ChangePasswordLog::getSource)
                .containsExactlyInAnyOrder(ChangePasswordSource.HOST_SSH, ChangePasswordSource.PLATFORM_STORED);
        // 目标快照列两个来源都要有 —— 否则账号被删后这行就说不清改的是哪台机器上的谁
        assertThat(page.records()).allSatisfy(r -> {
            assertThat(r.getIp()).isEqualTo(acc.getIp());
            assertThat(r.getPort()).isEqualTo(22);
            assertThat(r.getUsername()).isEqualTo("root");
            assertThat(r.getAccountId()).isEqualTo(acc.getId());
        });

        // 详情投影仍排除两列密文 —— 这是"可离线爆破的密码等价物", 任何 API 都不返回
        ChangePasswordLog detail = changePasswordLogService.detail(hostRow.getId());
        assertThat(detail).isNotNull();
        assertThat(detail.getOldPasswordCipher()).isNull();
        assertThat(detail.getNewPasswordCipher()).isNull();
        assertThat(detail.getCommandLog()).contains("chpasswd");
    }

    @Test
    void pageByTask_onlyReturnsHostSshRows() {
        HostAccount acc = createAccount("10.10.10.6", "root", AccountType.ROOT);
        changePasswordLogService.recordPlatformStored(acc.getId(), acc.getIp(), 22, "root",
                "tester", null, "c");
        ChangePasswordLog hostRow = new ChangePasswordLog();
        hostRow.setTaskId("task-xyz");
        hostRow.setAccountId(acc.getId());
        hostRow.setIp(acc.getIp());
        hostRow.setPort(22);
        hostRow.setUsername("root");
        hostRow.setResult(CheckResult.FAILED);
        hostRow.setCategory(FailureCategory.STATE_UNKNOWN);
        changePasswordLogService.recordHostChange(hostRow);

        var page = changePasswordLogService.pageByTask("task-xyz", 1, 20);
        assertThat(page.total()).isEqualTo(1);
        ChangePasswordLog row = page.records().getFirst();
        assertThat(row.getCategory()).isEqualTo(FailureCategory.STATE_UNKNOWN);
        // 矛盾的失败行同样带着新密码密文 (库里可查, 但 API 永不返回) —— 这是假失败时的找回路径
        ChangePasswordLog detail = changePasswordLogService.detail(row.getId());
        assertThat(detail.getNewPasswordCipher()).isNull();   // 投影排除
    }

    // ============== D11: 不可重试 + 不可调度 ==============

    @Test
    void changePasswordOp_declaresNotRetryable() {
        assertThat(registry.findRequired("changePassword").retryable())
                .as("改密任务禁止重试: config 里带着当次要设置的新密码, 重跑 = 把旧密码再设一遍")
                .isFalse();
        assertThat(registry.findRequired("checkSsh").retryable()).isTrue();
    }

    @Test
    void retry_rejectedForChangePasswordTask() {
        Task failed = new Task();
        failed.setOpName("changePassword");
        failed.setStatus(TaskStatus.FAILED);
        failed.setConfigJson("{}");
        failed.setTriggerType(io.github.alablan.stoneplus.task.enums.TaskTriggerType.MANUAL);
        failed.setOperator("tester");
        failed.setMaxRetry(0);
        failed.setRetryCount(0);
        taskMapper.insert(failed);

        assertThatThrownBy(() -> taskService.retry(failed.getId(), "tester"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持重试");
    }

    @Test
    void scheduledOperationsEndpoint_doesNotOfferChangePassword() throws Exception {
        // 可调度白名单不注册 changePassword 即天然排除 (SPEC §2.4 / D9)
        mockMvc.perform(get("/scheduled-tasks/operations"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("changePassword"))));
    }
}
