package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code GET /accounts/expiring} (及共用 toPageVO 的 {@code GET /accounts})
 * 「最近一次过期时间查询」标注契约.
 * <p>
 * 数据源: {@code host_account_check_log} 最近一条 EXPIRE_QUERY 行 (Controller toPageVO 批量反查,
 * 两段式 MAX(check_time) JOIN). 语义: password_expire_time 是"上次成功查询"的快照 — 最近一次
 * 查询 FAILED → 该值可信度存疑 (主机实况未知, 前端打「查询失败」tag); 之后查询成功 → 标注消除;
 * 从未查询 → null (三态, 对齐 lastCheckResult 的 UNCHECKED 语义).
 * <p>
 * check_log 行用 mapper 显式插入 (check_time 手工指定): recordExpireQuery 写 Instant.now(),
 * 同秒内两条会让 MAX(check_time) 打平触发 putIfAbsent 去重歧义, 用确定时间戳避开.
 *
 * @author Yanglf
 */
class AccountExpiringPageIT extends IntegrationTestBase {

    /** 基准时间: 5 分钟前 (截断到秒, 与 DATETIME 秒级精度对齐) */
    private static final Instant T0 = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(300);

    @Test
    @DisplayName("expiring_latestFailed_true: 最近一条 EXPIRE_QUERY=FAILED → lastExpireQueryFailed=true")
    void expiring_latestFailed_marksTrue() throws Exception {
        HostAccount acc = expiringAccount("172.16.9.10", "u_exp_fail");
        insertExpireQueryRow(acc.getId(), T0, false, FailureCategory.NETWORK_ERROR);

        Map<String, Object> row = fetchRow("/accounts/expiring?days=7", acc.getId());
        assertThat(row.get("lastExpireQueryFailed"))
                .as("最近一次过期查询失败 → 快照值可信度存疑")
                .isEqualTo(Boolean.TRUE);
        assertThat(row.get("lastExpireQueryTime")).isNotNull();
    }

    @Test
    @DisplayName("expiring_latestSuccess_clearsFailed: 失败后再次成功 → lastExpireQueryFailed=false (标注消除)")
    void expiring_latestSuccess_clearsFailed() throws Exception {
        HostAccount acc = expiringAccount("172.16.9.20", "u_exp_recovered");
        insertExpireQueryRow(acc.getId(), T0, false, FailureCategory.NETWORK_ERROR);
        insertExpireQueryRow(acc.getId(), T0.plusSeconds(120), true, null);

        Map<String, Object> row = fetchRow("/accounts/expiring?days=7", acc.getId());
        assertThat(row.get("lastExpireQueryFailed"))
                .as("最近一次查询成功 → 快照即该次结果, 标注消除")
                .isEqualTo(Boolean.FALSE);
        assertThat(row.get("lastExpireQueryTime")).isNotNull();
    }

    @Test
    @DisplayName("expiring_noHistory_null: 从未过期查询 → lastExpireQueryFailed/Time 均 null (三态第三档)")
    void expiring_noHistory_null() throws Exception {
        HostAccount acc = expiringAccount("172.16.9.30", "u_exp_never");

        Map<String, Object> row = fetchRow("/accounts/expiring?days=7", acc.getId());
        assertThat(row.get("lastExpireQueryFailed")).isNull();
        assertThat(row.get("lastExpireQueryTime")).isNull();
    }

    @Test
    @DisplayName("accounts_page_sameFill: /accounts 清单与 /expiring 共用 toPageVO → 标注同口径")
    void accounts_page_sameFill() throws Exception {
        HostAccount acc = expiringAccount("172.16.9.40", "u_exp_list");
        insertExpireQueryRow(acc.getId(), T0, false, FailureCategory.AUTH_FAIL);

        Map<String, Object> row = fetchRow("/accounts?ip=172.16.9.40", acc.getId());
        assertThat(row.get("lastExpireQueryFailed")).isEqualTo(Boolean.TRUE);
    }

    // ============== 测试数据快捷构造 ==============

    /** 建一个落在临期窗口内 (3 天后过期) 的账号 — 只写 expire_time, 不产生 check_log 行 */
    private HostAccount expiringAccount(String ip, String username) {
        HostAccount acc = createAccount(ip, username, AccountType.NORMAL);
        accountService.updatePasswordExpireTime(acc.getId(), Instant.now().plus(Duration.ofDays(3)));
        return acc;
    }

    /** 显式插入 EXPIRE_QUERY 历史行 (check_time 手工指定, 避开同秒歧义) */
    private void insertExpireQueryRow(String accountId, Instant checkTime,
                                      boolean success, FailureCategory category) {
        HostAccountCheckLog log = new HostAccountCheckLog();
        log.setAccountId(accountId);
        log.setCheckType(CheckType.EXPIRE_QUERY);
        log.setCheckTime(checkTime);
        log.setResult(success ? CheckResult.SUCCESS : CheckResult.FAILED);
        log.setCategory(category);
        log.setMessage(success ? null : "exit=1 stderr=mock failure");
        checkLogMapper.insert(log);
    }

    /** 请求分页接口并按 id 取出目标行 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> fetchRow(String url, String accountId) throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.get(url))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        Map<String, Object> resp = JsonUtils.fromJson(body, new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code")).isEqualTo(0);
        Map<String, Object> data = (Map<String, Object>) resp.get("data");
        List<Map<String, Object>> records = (List<Map<String, Object>>) data.get("records");
        assertThat(records).isNotNull();
        return records.stream()
                .filter(r -> accountId.equals(r.get("id")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("账号未出现在分页结果: " + url + " id=" + accountId));
    }
}
