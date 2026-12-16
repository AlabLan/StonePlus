package io.github.alablan.stoneplus.e2e;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.dto.operation.AccountIdListFilterRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * {@code GET /accounts/{id}/last-check-task} HTTP E2E (refactor v2 commit 6 重写).
 * <p>
 * 业务语义: 前端展示账号详情时, 想知道 "这个账号最近一次被哪个 checkSsh 任务覆盖".
 * <p>
 * refactor v2: URL 三段式 ({@code /check/batch} / {@code /check/all}), trigger 字符串
 * 由 {@code manual_all_check} 收敛为 {@code manual_check_ssh} (单/批/全统一).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {"stone-plus.task.worker.scheduler-enabled=true"})
class AccountLastCheckTaskE2EIT extends IntegrationTestBase {

    @Autowired
    ObjectMapper objectMapper;

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("single check: POST 后 GET last-check-task 返回匹配的 task")
    void lastCheckTask_singleCheck_returnsLatest() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_e2e_single", AccountType.ROOT);

        // POST /accounts/{id}/check
        String submitResp = mockMvc.perform(
                        MockMvcRequestBuilders.post("/accounts/{id}/check", acc.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(submitResp).contains("\"status\":\"PENDING\"");

        // 等 Worker 跑完 + 反查能命中 (避免 PENDING 状态误判)
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> taskService.findLatestTaskByTarget("checkSsh", acc.getId()).isPresent());

        // GET /accounts/{id}/last-check-task
        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/last-check-task", acc.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();

        Map<String, Object> resp = JsonUtils.fromJson(body, new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code")).as("success response code = 0").isEqualTo(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) resp.get("data");
        assertThat(data).isNotNull();
        assertThat(data.get("id")).as("data.id 必须存在").isNotNull();
        assertThat(data.get("opName")).as("反查 op 必须是 checkSsh").isEqualTo("checkSsh");
    }

    @Test
    @DisplayName("no prior check: GET last-check-task 返回 code=30050 (TASK_NOT_FOUND)")
    void lastCheckTask_noPriorCheck_returnsErrorCode() throws Exception {
        HostAccount acc = createAccount("127.0.0.1", "u_e2e_noprior", AccountType.ROOT);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/last-check-task", acc.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();

        Map<String, Object> resp = JsonUtils.fromJson(body, new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code"))
                .as("无历史任务应返回 TASK_NOT_FOUND (30050)")
                .isEqualTo(30050);
        assertThat(resp.get("data"))
                .as("data 必须为 null")
                .isNull();
    }

    @Test
    @DisplayName("batch check: 两个账号的 last-check-task 都返回同一个 taskId")
    void lastCheckTask_batchCheck_returnsSharedTask() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount a = createAccount("127.0.0.1", "u_e2e_ba", AccountType.ROOT);
        HostAccount b = createAccount("127.0.0.1", "u_e2e_bb", AccountType.NORMAL);

        AccountIdListFilterRequest req = new AccountIdListFilterRequest(
                List.of(a.getId(), b.getId()), null, null);
        MvcResult submit = mockMvc.perform(
                        MockMvcRequestBuilders.post("/accounts/check/batch")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        String submitBody = submit.getResponse().getContentAsString();
        @SuppressWarnings("unchecked")
        Map<String, Object> submitData = (Map<String, Object>) JsonUtils.fromJson(submitBody,
                new TypeReference<Map<String, Object>>() {}).get("data");
        String batchTaskId = (String) submitData.get("id");

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> taskService.findLatestTaskByTarget("checkSsh", a.getId()).isPresent());

        // 两个账号 GET last-check-task, 都返回 batchTaskId
        for (String accountId : List.of(a.getId(), b.getId())) {
            MvcResult r = mockMvc.perform(
                            MockMvcRequestBuilders.get("/accounts/{id}/last-check-task", accountId))
                    .andExpect(MockMvcResultMatchers.status().isOk())
                    .andReturn();
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = JsonUtils.fromJson(r.getResponse().getContentAsString(),
                    new TypeReference<Map<String, Object>>() {});
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) resp.get("data");
            assertThat(data.get("id"))
                    .as("account " + accountId + " 应反查到批量 taskId")
                    .isEqualTo(batchTaskId);
        }
    }

    @Test
    @DisplayName("check-all: 反查 task 的 attributes_json.trigger = manual_check_ssh (refactor v2 收敛)")
    void lastCheckTask_checkAll_returnsManualCheckSsh() throws Exception {
        // 准备一个 VERIFIED host 下的账号 (check-all 才会包含)
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_e2e_all", AccountType.ROOT);

        // 触发 check-all
        mockMvc.perform(MockMvcRequestBuilders.post("/accounts/check/all"))
                .andExpect(MockMvcResultMatchers.status().isOk());

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> taskService.findLatestTaskByTarget("checkSsh", acc.getId()).isPresent());

        // 拿到 task, 直接读 trigger_reason 列验证
        var latest = taskService.findLatestTaskByTarget("checkSsh", acc.getId()).orElseThrow();
        String triggerReason = taskMapper.selectById(latest.getId()).getTriggerReason();
        assertThat(triggerReason)
                .as("refactor v2: trigger_reason 统一为 manual_check_ssh (无 _ALL 后缀)")
                .isEqualTo("manual_check_ssh");
    }
}
