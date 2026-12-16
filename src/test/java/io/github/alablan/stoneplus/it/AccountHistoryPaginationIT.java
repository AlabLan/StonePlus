package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * {@code GET /accounts/{id}/history} 分页契约 + 失败分类透传契约。
 * <p>
 * 设计目标:
 * <ul>
 *   <li>records 长度 = size (默认 20, 上限 200)</li>
 *   <li>total = 总行数</li>
 *   <li>response 含 category 字段 (FailureCategory 字符串, SUCCESS 行 Jackson non_null 隐藏)</li>
 *   <li>老 ?limit=50 直接 400 (Spring 严格参数匹配, hard-break)</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {"stone-plus.task.worker.scheduler-enabled=true"})
class AccountHistoryPaginationIT extends IntegrationTestBase {

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("history_defaultPagination_returnsPage: 默认 size=20, total=25, records=20")
    void history_defaultPagination_returnsPage() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        var acc = createAccount("127.0.0.1", "u_page1", AccountType.ROOT);

        // 直接插 25 行 host_account_check_log, 跳过 SSH (减少测试时间)
        insertCheckLogs(acc.getId(), 25, CheckResult.SUCCESS, null);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/history", acc.getId())
                                .param("current", "1").param("size", "20"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> page = parseData(result);
        assertThat(((Number) page.get("total")).intValue()).isEqualTo(25);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) page.get("records");
        assertThat(records).hasSize(20);
    }

    @Test
    @DisplayName("history_secondPage_returnsRemainder: current=2, size=20 → records=5")
    void history_secondPage_returnsRemainder() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        var acc = createAccount("127.0.0.1", "u_page2", AccountType.ROOT);

        insertCheckLogs(acc.getId(), 25, CheckResult.SUCCESS, null);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/history", acc.getId())
                                .param("current", "2").param("size", "20"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> page = parseData(result);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) page.get("records");
        assertThat(records).hasSize(5);
        assertThat(((Number) page.get("total")).intValue()).isEqualTo(25);
    }

    @Test
    @DisplayName("history_sizeOver200_capsAt200: 防御性 size 上限")
    void history_sizeOver200_capsAt200() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        var acc = createAccount("127.0.0.1", "u_page_cap", AccountType.ROOT);

        insertCheckLogs(acc.getId(), 250, CheckResult.SUCCESS, null);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/history", acc.getId())
                                .param("current", "1").param("size", "999"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> page = parseData(result);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) page.get("records");
        assertThat(records.size())
                .as("size 上限 200, 即使传 999 也最多 200 条")
                .isLessThanOrEqualTo(200);
    }

    @Test
    @DisplayName("history_includesCategory: SUCCESS=null, FAIL=AUTH_FAIL 都能透传")
    void history_includesCategory() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        var acc = createAccount("127.0.0.1", "u_cat", AccountType.ROOT);

        // 1 行 SUCCESS (category=null) + 1 行 FAILED (category=AUTH_FAIL)
        insertCheckLogs(acc.getId(), 1, CheckResult.SUCCESS, null);
        insertCheckLogs(acc.getId(), 1, CheckResult.FAILED, FailureCategory.AUTH_FAIL);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/history", acc.getId())
                                .param("current", "1").param("size", "20"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> page = parseData(result);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) page.get("records");
        assertThat(records).hasSize(2);

        boolean successFound = false, authFailFound = false;
        for (Map<String, Object> rec : records) {
            String resultStr = (String) rec.get("result");
            if ("SUCCESS".equals(resultStr)) {
                // Jackson non_null 策略: SUCCESS 行 category 不应在 JSON 中出现
                assertThat(rec.get("category"))
                        .as("SUCCESS 行的 category 字段应为 null (Jackson non_null 隐藏)")
                        .isNull();
                successFound = true;
            } else if ("FAILED".equals(resultStr)) {
                assertThat(rec.get("category"))
                        .as("FAILED 行的 category 字段必须 = AUTH_FAIL")
                        .isEqualTo("AUTH_FAIL");
                authFailFound = true;
            }
        }
        assertThat(successFound).isTrue();
        assertThat(authFailFound).isTrue();
    }

    @Test
    @DisplayName("history_oldLimitParam_rejected: hard-break ?limit 参数 (HTTP 200 + code=10000 BAD_REQUEST)")
    void history_oldLimitParam_returns400() throws Exception {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        var acc = createAccount("127.0.0.1", "u_limit", AccountType.ROOT);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/{id}/history", acc.getId())
                                .param("limit", "50"))     // 老参数, 不再接受
                .andExpect(MockMvcResultMatchers.status().isOk())     // BusinessException 经 GlobalExceptionHandler 转 Result.fail, HTTP 仍 200
                .andReturn();
        // 业务 code = 10000 (BAD_REQUEST)
        Map<String, Object> resp = JsonUtils.fromJson(result.getResponse().getContentAsString(),
                new TypeReference<Map<String, Object>>() {});
        assertThat(resp.get("code"))
                .as("老 ?limit 参数必须被拒绝 (BusinessException BAD_REQUEST)")
                .isEqualTo(10000);
        assertThat((String) resp.get("message"))
                .as("错误信息提示用 current/size 分页")
                .contains("limit");
    }

    // ============== 辅助 ==============

    /**
     * 直接插 N 行 host_account_check_log, 跳过 SSH (减少测试时间).
     * 注意: HostAccountCheckLog 是 CreateOnlyBaseEntity, 没有 update 字段,
     * 但 check_time 必须不同才能验证分页排序.
     */
    private void insertCheckLogs(String accountId, int count, CheckResult result, FailureCategory category) {
        Instant baseTime = Instant.now();
        for (int i = 0; i < count; i++) {
            HostAccountCheckLog log = new HostAccountCheckLog();
            log.setAccountId(accountId);
            log.setCheckType(CheckType.LOGIN_CHECK);
            // check_time 间隔 1ms 倒序, 让最新在最前
            log.setCheckTime(baseTime.minusMillis(i));
            log.setResult(result);
            log.setCategory(category);
            log.setPassword("encrypted-pwd-snapshot");
            log.setMessage(result == CheckResult.SUCCESS ? "ok" : "fail");
            checkLogMapper.insert(log);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseData(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        Map<String, Object> resp = JsonUtils.fromJson(body, new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code")).isEqualTo(0);
        return (Map<String, Object>) resp.get("data");
    }
}