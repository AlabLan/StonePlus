package io.github.alablan.stoneplus.e2e;

import io.github.alablan.stoneplus.host.dto.operation.AccountIdListFilterRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * checkSsh 端到端 IT (refactor v2 commit 6 重写).
 * <p>
 * <b>URL 三段式</b> (替代 commit 2 删除的旧 URL):
 * <ul>
 *   <li>{@code POST /accounts/{id}/check} — 单条</li>
 *   <li>{@code POST /accounts/check/batch} — 批量 (body: AccountIdListFilterRequest)</li>
 *   <li>{@code POST /accounts/check/all} — 全量</li>
 * </ul>
 * 全部走 {@code submitCheck(..., MANUAL_CHECK_SSH)} (trigger 字符串 = {@code manual_check_ssh}).
 * <p>
 * 业务端统一异步: HTTP submit → task PENDING → Worker @Scheduled poll 跑 SSH → ResultHandler
 * 写回 last_check_* 与 host_account_check_log.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        "stone-plus.task.worker.scheduler-enabled=true"
})
class CheckOperationE2EIT extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("single check: POST /accounts/{id}/check → 200 + PENDING(totalCount=1) → Worker → SUCCESS + 1 history")
    void singleCheckSuccess() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_single", AccountType.ROOT);

        String responseJson = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/accounts/{id}/check", acc.getId()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(responseJson).contains("\"status\":\"PENDING\"");
        assertThat(responseJson).contains("\"totalCount\":1");

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    HostAccount a = accountMapper.selectById(acc.getId());
                    return a.getLastCheckResult() == CheckResult.SUCCESS;
                });

        HostAccount after = accountMapper.selectById(acc.getId());
        assertThat(after.getLastCheckResult()).isEqualTo(CheckResult.SUCCESS);

        await().atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> checkLogMapper.selectCount(
                        Wrappers.<HostAccountCheckLog>lambdaQuery()
                                .eq(HostAccountCheckLog::getAccountId, acc.getId())
                                .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK)) == 1);

        List<HostAccountCheckLog> logs = checkLogMapper.selectList(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getAccountId, acc.getId())
                        .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK));
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(logs.get(0).getCategory()).isNull();
    }

    @Test
    @DisplayName("batch check: POST /accounts/check/batch → 3 个账号混合成功/失败 → history 3 条")
    void batchCheckMixed() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount good1 = createAccount("127.0.0.1", "u_b1", AccountType.ROOT);
        HostAccount good2 = createAccount("127.0.0.1", "u_b2", AccountType.NORMAL);
        HostAccount bad = createAccountWithPlainPassword("127.0.0.1", "u_b3",
                AccountType.NORMAL, "WRONG");

        AccountIdListFilterRequest req = new AccountIdListFilterRequest(
                List.of(good1.getId(), good2.getId(), bad.getId()), null, null);

        String responseJson = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/accounts/check/batch")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(responseJson).contains("\"totalCount\":3");
        assertThat(responseJson).contains("\"status\":\"PENDING\"");

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    List<HostAccount> accounts = accountMapper.selectBatchIds(
                            List.of(good1.getId(), good2.getId(), bad.getId()));
                    return accounts.stream()
                            .allMatch(a -> a.getLastCheckResult() != null);
                });

        HostAccount g1 = accountMapper.selectById(good1.getId());
        HostAccount g2 = accountMapper.selectById(good2.getId());
        HostAccount b = accountMapper.selectById(bad.getId());
        assertThat(g1.getLastCheckResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(g2.getLastCheckResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(b.getLastCheckResult()).isEqualTo(CheckResult.FAILED);

        await().atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> {
                    long cnt = checkLogMapper.selectCount(
                            Wrappers.<HostAccountCheckLog>lambdaQuery()
                                    .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK)
                                    .in(HostAccountCheckLog::getAccountId,
                                            List.of(good1.getId(), good2.getId(), bad.getId())));
                    return cnt == 3;
                });

        List<HostAccountCheckLog> allLogs = checkLogMapper.selectList(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK)
                        .in(HostAccountCheckLog::getAccountId,
                                List.of(good1.getId(), good2.getId(), bad.getId())));
        assertThat(allLogs).hasSize(3);
        assertThat(allLogs.stream()
                .filter(l -> l.getAccountId().equals(good1.getId()) || l.getAccountId().equals(good2.getId()))
                .allMatch(l -> l.getCategory() == null)).isTrue();
        HostAccountCheckLog badLog = allLogs.stream()
                .filter(l -> l.getAccountId().equals(bad.getId()))
                .findFirst().orElseThrow();
        assertThat(badLog.getResult()).isEqualTo(CheckResult.FAILED);
        assertThat(badLog.getCategory()).isEqualTo(io.github.alablan.stoneplus.ssh.core.FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("batch check: 重复 ID 静默去重, totalCount=去重后数, history 不会重复")
    void batchCheckDuplicateIds_deduped() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount g1 = createAccount("127.0.0.1", "u_dup1", AccountType.ROOT);
        HostAccount g2 = createAccount("127.0.0.1", "u_dup2", AccountType.NORMAL);

        AccountIdListFilterRequest req = new AccountIdListFilterRequest(
                List.of(g1.getId(), g2.getId(), g1.getId(), g2.getId()), null, null);

        String responseJson = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/accounts/check/batch")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(responseJson).contains("\"totalCount\":2");

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> checkLogMapper.selectCount(
                        Wrappers.<HostAccountCheckLog>lambdaQuery()
                                .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK)
                                .in(HostAccountCheckLog::getAccountId,
                                        List.of(g1.getId(), g2.getId()))) == 2);
    }

    @Test
    @DisplayName("check-all: POST /accounts/check/all → 包含 UNVERIFIED/VERIFIED/FAILED 下的账号, 排除 DISABLED 下的账号")
    void checkAll_hostStatusMatrix_excludesDisabled() throws Exception {
        // h1 (127.0.0.1, sshd 在线): VERIFIED → 2 个账号
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        Host h1 = hostMapper.selectByIp("127.0.0.1");
        h1.setStatus(io.github.alablan.stoneplus.host.entity.HostStatus.VERIFIED);
        hostMapper.updateById(h1);
        HostAccount a0 = createAccount("127.0.0.1", "u_a0", AccountType.ROOT);
        HostAccount a1extra = createAccount("127.0.0.1", "u_a1", AccountType.NORMAL);

        // h2 (127.0.0.2, 不可达): FAILED → 账号应被 check (SSH 会失败但 history 仍写)
        // 不可达 IP 的预检耗时取决于网络对它的行为: 秒回 ICMP 不可达则瞬时失败;
        // 丢包型网络 (含本机防火墙对非 127.0.0.1 回环的过滤) 则等满两段式 3s+15s ≈ 18.2s —
        // 故下方 awaitility 窗口取 30s, 两种网络都能过
        createHost("127.0.0.2");
        Host h2 = hostMapper.selectByIp("127.0.0.2");
        h2.setStatus(io.github.alablan.stoneplus.host.entity.HostStatus.FAILED);
        hostMapper.updateById(h2);
        HostAccount a2 = createAccount("127.0.0.2", "u_a2", AccountType.NORMAL);

        // h3 (127.0.0.3): DISABLED → 账号应被排除, 不进 task
        createHost("127.0.0.3");
        Host h3 = hostMapper.selectByIp("127.0.0.3");
        h3.setStatus(io.github.alablan.stoneplus.host.entity.HostStatus.DISABLED);
        hostMapper.updateById(h3);
        HostAccount a3 = createAccount("127.0.0.3", "u_a3", AccountType.NORMAL);

        // 总可检查账号 = 3 (a0, a1extra, a2); a3 DISABLED, 排除
        String responseJson = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/accounts/check/all"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(responseJson).contains("\"totalCount\":3");

        // 30s = 预检最坏 18.2s (两段式 3s+0.2s+15s, 丢包型网络) + SSH 校验约 1s + 余量
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    long cnt = checkLogMapper.selectCount(
                            Wrappers.<HostAccountCheckLog>lambdaQuery()
                                    .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK)
                                    .in(HostAccountCheckLog::getAccountId,
                                            List.of(a0.getId(), a1extra.getId(), a2.getId())));
                    return cnt == 3;
                });

        long a3Logs = checkLogMapper.selectCount(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getAccountId, a3.getId())
                        .eq(HostAccountCheckLog::getCheckType, CheckType.LOGIN_CHECK));
        assertThat(a3Logs).isEqualTo(0);
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchHashSet() {
        new java.util.HashSet<String>();
    }
}
