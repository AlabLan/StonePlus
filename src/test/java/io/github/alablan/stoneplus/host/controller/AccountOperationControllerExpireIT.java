package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.host.dto.operation.AccountIdListFilterRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.awaitility.Awaitility.await;

/**
 * {@link AccountOperationController} getExpireTime 端点 MockMvc 测试 (refactor v2 commit 6 重写).
 * <p>
 * <b>URL 三段式</b> (替代 commit 2 删除的旧 URL):
 * <ul>
 *   <li>{@code POST /accounts/{id}/check-expire} — 单条</li>
 *   <li>{@code POST /accounts/check-expire/batch} — 批量 (body: AccountIdListFilterRequest)</li>
 *   <li>{@code POST /accounts/check-expire/all} — 全量 (body 可选, hostStatusFilter)</li>
 *   <li>{@code GET  /accounts/{id}/last-expire-task} — 反查最近任务 (找不到 30050)</li>
 * </ul>
 * 全部走 {@code IAccountOperationService.submitExpire(accountIds, hostStatusFilter, MANUAL_GET_EXPIRE_TIME)}.
 * <p>
 * refactor v2: max-batch-size 配置 + 校验已删, 批量无上限 (反压由 task worker 池 + sshExecutor 承担).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        "stone-plus.task.worker.scheduler-enabled=true"
})
class AccountOperationControllerExpireIT extends IntegrationTestBase {

    private static final String TEST_IP = "127.0.0.1";

    private static final String CHAGE_FUTURE = """
            Last password change                                    : Jan 01, 2024
            Password expires                                        : Dec 31, 2099
            Password inactive                                       : never
            Account expires                                         : never
            """;

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void resetCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("LC_ALL=C chage -l testuser", CannedCommands.Output.ok(CHAGE_FUTURE))
                .defaultOutput(CannedCommands.Output.ok(CHAGE_FUTURE))
                .build());
    }

    private HostAccount stubAccount(String username) {
        createHostWithSshPort(TEST_IP, EmbeddedSshdExtension.port());
        return createAccount(TEST_IP, username, AccountType.ROOT);
    }

    // ============== 新 URL 端点 ==============

    @Test
    @DisplayName("POST /accounts/{id}/check-expire → 200 + TaskVO{PENDING, totalCount=1}")
    void checkSingle() throws Exception {
        HostAccount acc = stubAccount("testuser");

        mockMvc.perform(post("/accounts/{id}/check-expire", acc.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.totalCount").value(1));
    }

    @Test
    @DisplayName("POST /accounts/check-expire/batch body={accountIds:[2]} → 200 + totalCount=2")
    void checkBatch() throws Exception {
        HostAccount a1 = stubAccount("u_b1");
        HostAccount a2 = stubAccount("u_b2");
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("LC_ALL=C chage -l u_b1", CannedCommands.Output.ok(CHAGE_FUTURE))
                .on("LC_ALL=C chage -l u_b2", CannedCommands.Output.ok(CHAGE_FUTURE))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        AccountIdListFilterRequest req = new AccountIdListFilterRequest(
                List.of(a1.getId(), a2.getId()), null, null);

        mockMvc.perform(post("/accounts/check-expire/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    @Test
    @DisplayName("POST /accounts/check-expire/all 无 body → 200 + totalCount>=1")
    void checkAll_noBody() throws Exception {
        stubAccount("u_all");

        mockMvc.perform(post("/accounts/check-expire/all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount")
                        .value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("POST /accounts/check-expire/all body={hostStatusFilter:UNVERIFIED} → 200 (DTO 单值字段)")
    void checkAll_withFilterBody() throws Exception {
        stubAccount("u_allf");

        // 2026-08 refactor: DTO hostStatusFilter 由 Set<HostStatus> 改为单值 HostStatus (hard-break)
        AccountIdListFilterRequest req = new AccountIdListFilterRequest(
                null, null, io.github.alablan.stoneplus.host.entity.HostStatus.UNVERIFIED);

        mockMvc.perform(post("/accounts/check-expire/all")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount")
                        .value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    // ============== 反查入口 ==============

    @Test
    @DisplayName("GET /accounts/{id}/last-expire-task 找不到时 → HTTP 200 + body.code=30050")
    void lastExpireTask_notFound() throws Exception {
        HostAccount acc = stubAccount("u_no_history");

        mockMvc.perform(get("/accounts/{id}/last-expire-task", acc.getId()))
                .andExpect(status().isOk())  // HTTP 200, body.code 业务码
                .andExpect(jsonPath("$.code").value(30050));
    }

    @Test
    @DisplayName("GET /accounts/{id}/last-expire-task 找到时 → 200 + code=0 + TaskVO{id, opName=getExpireTime}")
    void lastExpireTask_found() throws Exception {
        HostAccount acc = stubAccount("u_with_history");

        // 提交一次 getExpireTime, 等 worker 落 expire_time
        mockMvc.perform(post("/accounts/{id}/check-expire", acc.getId()))
                .andExpect(status().isOk());

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> accountMapper.selectById(acc.getId()).getPasswordExpireTime() != null);

        mockMvc.perform(get("/accounts/{id}/last-expire-task", acc.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").isNotEmpty())
                .andExpect(jsonPath("$.data.opName").value("getExpireTime"));
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchHashSet() {
        new HashSet<String>();
    }
}
