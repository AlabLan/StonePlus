package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code GET /accounts/check-stats} 当前快照契约.
 * <p>
 * 数据源: {@code host_account.last_check_result} / {@code last_check_category} (实时, 无时间窗口).
 * 覆盖: 空数据 / 未校验账号 / 7 类失败分布 / hostId 过滤 / category=NULL 但 result=FAILED 边界.
 *
 * @author Yanglf
 */
class AccountCheckStatsIT extends IntegrationTestBase {

    @Test
    @DisplayName("checkStats_emptyData_returnsAllZeros: 无 host / 无 account → 10 字段全 0")
    void checkStats_emptyData_returnsAllZeros() throws Exception {
        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> stats = parseData(result);

        assertThat(((Number) stats.get("totalCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("successCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("failedCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("authFailCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("networkErrorCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("tooManyAuthFailuresCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("passwordExpiredCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("connectTimeoutCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("commandTimeoutCount")).longValue()).isEqualTo(0L);
        assertThat(((Number) stats.get("unknownCount")).longValue()).isEqualTo(0L);
    }

    @Test
    @DisplayName("checkStats_unverifiedAccountCountsInTotalOnly: 未校验账号计入 totalCount, 不计入 success/failed/分类")
    void checkStats_unverifiedAccountCountsInTotalOnly() throws Exception {
        var acc1 = createAccount("172.16.0.10", "u_success", AccountType.ROOT);
        var acc2 = createAccount("172.16.0.10", "u_fail", AccountType.ROOT);
        var acc3 = createAccount("172.16.0.10", "u_never_checked", AccountType.ROOT);

        // 1 SUCCESS + 1 FAILED + 1 未校验 (不调 recordCheckResult)
        accountService.recordCheckResult(acc1.getId(), true, null);
        accountService.recordCheckResult(acc2.getId(), false, FailureCategory.AUTH_FAIL);
        // acc3 不调 recordCheckResult, last_check_time=NULL, last_check_result=NULL

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> stats = parseData(result);

        assertThat(((Number) stats.get("totalCount")).longValue())
                .as("totalCount = 纳管账号总数 = 3 (含未校验)")
                .isEqualTo(3L);
        assertThat(((Number) stats.get("successCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("failedCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("authFailCount")).longValue())
                .as("未校验账号不计入分类")
                .isEqualTo(1L);
        assertThat(((Number) stats.get("networkErrorCount")).longValue()).isEqualTo(0L);
    }

    @Test
    @DisplayName("checkStats_sevenCategories_aggregateExactly: 1 SUCCESS + 7 类 FAILED 各 1 → 字段精确匹配")
    void checkStats_sevenCategories_aggregateExactly() throws Exception {
        var host = createHost("172.16.0.20");
        var acc = createAccount("172.16.0.20", "u_stats", AccountType.ROOT);

        // 1 SUCCESS + 7 类 FAILED 各 1
        accountService.recordCheckResult(acc.getId(), true, null);
        // 同一账号连续 7 次不同 category 的失败 → 只有最后一次的 last_check_category 生效
        // (last_check_category 是单字段, 不是历史聚合). 这里用 7 个独立账号分别注入.
        createAccount("172.16.0.20", "u_auth_fail", AccountType.ROOT);
        var accAuthFail = accountMapper.selectByIpAndUsername("172.16.0.20", "u_auth_fail");
        accountService.recordCheckResult(accAuthFail.getId(), false, FailureCategory.AUTH_FAIL);

        createAccount("172.16.0.20", "u_network", AccountType.ROOT);
        var accNetwork = accountMapper.selectByIpAndUsername("172.16.0.20", "u_network");
        accountService.recordCheckResult(accNetwork.getId(), false, FailureCategory.NETWORK_ERROR);

        createAccount("172.16.0.20", "u_too_many", AccountType.ROOT);
        var accTooMany = accountMapper.selectByIpAndUsername("172.16.0.20", "u_too_many");
        accountService.recordCheckResult(accTooMany.getId(), false, FailureCategory.TOO_MANY_AUTH_FAILURES);

        createAccount("172.16.0.20", "u_pwd_expired", AccountType.ROOT);
        var accPwdExpired = accountMapper.selectByIpAndUsername("172.16.0.20", "u_pwd_expired");
        accountService.recordCheckResult(accPwdExpired.getId(), false, FailureCategory.PASSWORD_EXPIRED);

        createAccount("172.16.0.20", "u_conn_timeout", AccountType.ROOT);
        var accConnTimeout = accountMapper.selectByIpAndUsername("172.16.0.20", "u_conn_timeout");
        accountService.recordCheckResult(accConnTimeout.getId(), false, FailureCategory.CONNECT_TIMEOUT);

        createAccount("172.16.0.20", "u_cmd_timeout", AccountType.ROOT);
        var accCmdTimeout = accountMapper.selectByIpAndUsername("172.16.0.20", "u_cmd_timeout");
        accountService.recordCheckResult(accCmdTimeout.getId(), false, FailureCategory.COMMAND_TIMEOUT);

        createAccount("172.16.0.20", "u_unknown", AccountType.ROOT);
        var accUnknown = accountMapper.selectByIpAndUsername("172.16.0.20", "u_unknown");
        accountService.recordCheckResult(accUnknown.getId(), false, FailureCategory.UNKNOWN);

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats")
                                .param("hostId", host.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> stats = parseData(result);

        assertThat(((Number) stats.get("totalCount")).longValue()).isEqualTo(8L);
        assertThat(((Number) stats.get("successCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("failedCount")).longValue()).isEqualTo(7L);
        assertThat(((Number) stats.get("authFailCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("networkErrorCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("tooManyAuthFailuresCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("passwordExpiredCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("connectTimeoutCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("commandTimeoutCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("unknownCount")).longValue()).isEqualTo(1L);
    }

    @Test
    @DisplayName("checkStats_hostIdFilter_scopesAggregation: hostId=null vs 指定 → 计数差异")
    void checkStats_hostIdFilter_scopesAggregation() throws Exception {
        var hostA = createHost("172.16.0.30");
        var hostB = createHost("172.16.0.31");
        var accA1 = createAccount("172.16.0.30", "u_a1", AccountType.ROOT);
        var accA2 = createAccount("172.16.0.30", "u_a2", AccountType.ROOT);
        var accB1 = createAccount("172.16.0.31", "u_b1", AccountType.ROOT);

        // hostA: 2 SUCCESS, hostB: 1 FAILED (AUTH_FAIL)
        accountService.recordCheckResult(accA1.getId(), true, null);
        accountService.recordCheckResult(accA2.getId(), true, null);
        accountService.recordCheckResult(accB1.getId(), false, FailureCategory.AUTH_FAIL);

        // 全平台: total=3, success=2, failed=1
        MvcResult allResult = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> allStats = parseData(allResult);
        assertThat(((Number) allStats.get("totalCount")).longValue()).isEqualTo(3L);
        assertThat(((Number) allStats.get("successCount")).longValue()).isEqualTo(2L);
        assertThat(((Number) allStats.get("failedCount")).longValue()).isEqualTo(1L);

        // hostA: total=2, success=2
        MvcResult aResult = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats")
                                .param("hostId", hostA.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> aStats = parseData(aResult);
        assertThat(((Number) aStats.get("totalCount")).longValue()).isEqualTo(2L);
        assertThat(((Number) aStats.get("successCount")).longValue()).isEqualTo(2L);
        assertThat(((Number) aStats.get("failedCount")).longValue()).isEqualTo(0L);

        // hostB: total=1, failed=1, auth_fail_count=1
        MvcResult bResult = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats")
                                .param("hostId", hostB.getId()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> bStats = parseData(bResult);
        assertThat(((Number) bStats.get("totalCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) bStats.get("failedCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) bStats.get("authFailCount")).longValue()).isEqualTo(1L);
    }

    @Test
    @DisplayName("checkStats_failedWithoutCategoryNotCountedInBreakdown: result=FAILED + category=NULL 不计入 7 分类")
    void checkStats_failedWithoutCategoryNotCountedInBreakdown() throws Exception {
        var acc = createAccount("172.16.0.40", "u_legacy", AccountType.ROOT);

        // 模拟历史脏数据: result=FAILED 但 category=NULL (老数据 / 异常路径)
        // 直接走 accountMapper.updateCheckResult (绕过 recordCheckResult 强校验 success=false 时 category 必填)
        accountMapper.updateCheckResult(acc.getId(), java.time.Instant.now(), CheckResult.FAILED, null, java.time.Instant.now());

        MvcResult result = mockMvc.perform(
                        MockMvcRequestBuilders.get("/accounts/check-stats"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> stats = parseData(result);

        assertThat(((Number) stats.get("totalCount")).longValue()).isEqualTo(1L);
        assertThat(((Number) stats.get("failedCount")).longValue())
                .as("result=FAILED 计入 failedCount")
                .isEqualTo(1L);
        assertThat(((Number) stats.get("unknownCount")).longValue())
                .as("category=NULL 不计入任何分类 (前端柱状图不显示)")
                .isEqualTo(0L);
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