package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.service.ScheduleTargetResolver;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
 * {@code GET /accounts/service-referenced} + 动态目标模式 {@code SERVICE_REFERENCED} 集成测试.
 * <p>
 * 覆盖 SPEC §3.6: 分页 / active·total 计数 / services 展开 / orphanServices / 状态同口径（D7）,
 * 以及 D3 真实数据回归锁（DISABLED 主机下的被引用账号必须被检出）。
 * <p>
 * 数据由各测试方法显式构造（IntegrationTestBase 双层清理保证类启动与每方法后库干净），
 * 不在 {@code @BeforeAll} 造库数据。
 *
 * @author Yanglf
 */
class ServiceReferencedAccountIT extends IntegrationTestBase {

    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ScheduleTargetResolver targetResolver;

    /** 孤儿账号 id: process_managed 引用它, 但 host_account 无对应行 */
    private static final String GHOST_ACCOUNT_ID = "ghost-account-id";

    @Test
    @DisplayName("分页 + active/total 计数 + services 活跃优先 + orphanServices + D3(DISABLED 账号在列)")
    void pagingCountsServicesAndOrphans() throws Exception {
        Setup s = setupReferencedData();

        Map<String, Object> data = fetchData("/accounts/service-referenced?size=100");
        // Jackson 小整数反序列化为 Integer, 用 Number 比较避免类型耦合
        assertThat(((Number) data.get("total")).longValue()).isEqualTo(2L);   // 孤儿不成为账号主体行
        List<Map<String, Object>> rows = recordsOf(data);
        assertThat(rows).hasSize(2);

        Map<String, Object> activeRow = rowOfAccount(rows, s.activeAcc.getId());
        assertThat(activeRow).isNotNull();
        assertThat(activeRow.get("activeServiceCount")).isEqualTo(1);
        assertThat(activeRow.get("totalServiceCount")).isEqualTo(2);
        List<Map<String, Object>> activeServices = (List<Map<String, Object>>) activeRow.get("services");
        assertThat(activeServices).hasSize(2);
        // 入库顺序是 DRAFT 在前, ACTIVE 在后 —— 断言活跃优先排序生效
        assertThat(activeServices.get(0).get("businessState")).isEqualTo("ACTIVE");
        assertThat(activeServices.get(1).get("businessState")).isEqualTo("DRAFT");
        assertThat(activeServices.get(0).get("username")).isEqualTo("u_active");
        assertThat(activeServices.get(0).get("hostIp")).isEqualTo("10.20.0.10");
        assertThat(activeServices.get(0).get("accountDeleted")).isEqualTo(false);

        // D3: DISABLED 主机下的被引用账号仍在结果里 (与全量检测有意不同)
        Map<String, Object> disabledRow = rowOfAccount(rows, s.disabledAcc.getId());
        assertThat(disabledRow).isNotNull();
        assertThat(((Map<String, Object>) disabledRow.get("account")).get("hostStatus"))
                .isEqualTo("DISABLED");
        assertThat(disabledRow.get("totalServiceCount")).isEqualTo(1);

        // 孤儿引用: 账号已删服务仍挂着 → username=null / accountDeleted=true
        List<Map<String, Object>> orphans = (List<Map<String, Object>>) rows.get(0).get("orphanServices");
        assertThat(orphans).hasSize(1);
        assertThat(orphans.get(0).get("username")).isNull();
        assertThat(orphans.get(0).get("accountDeleted")).isEqualTo(true);
        assertThat(orphans.get(0).get("hostIp")).isEqualTo("10.20.0.10");
    }

    @Test
    @DisplayName("D7: 状态字段与 /accounts/expiring 完全同口径 (复用 toPageVO)")
    void statusFieldsSameAsExpiringPage() throws Exception {
        Setup s = setupReferencedData();
        // 造一条 EXPIRE_QUERY=FAILED 历史: password_expire_time 是上次成功查询的旧值
        accountService.updatePasswordExpireTime(s.activeAcc.getId(),
                Instant.now().plus(Duration.ofDays(3)));
        Instant checkTime = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(300);
        HostAccountCheckLog log = new HostAccountCheckLog();
        log.setAccountId(s.activeAcc.getId());
        log.setCheckType(CheckType.EXPIRE_QUERY);
        log.setCheckTime(checkTime);
        log.setResult(CheckResult.FAILED);
        log.setCategory(FailureCategory.NETWORK_ERROR);
        log.setMessage("mock failure");
        checkLogMapper.insert(log);

        Map<String, Object> refAccount =
                (Map<String, Object>) rowOfAccount(recordsOf(fetchData("/accounts/service-referenced?size=100")),
                        s.activeAcc.getId()).get("account");
        Map<String, Object> expiringRow = recordsOf(fetchData("/accounts/expiring?days=7")).stream()
                .filter(r -> s.activeAcc.getId().equals(r.get("id")))
                .findFirst().orElseThrow(() -> new AssertionError("账号未出现在 /accounts/expiring"));

        assertThat(refAccount.get("lastExpireQueryFailed")).isEqualTo(expiringRow.get("lastExpireQueryFailed"));
        assertThat(refAccount.get("lastExpireQueryTime")).isEqualTo(expiringRow.get("lastExpireQueryTime"));
        assertThat(refAccount.get("passwordExpireTime")).isEqualTo(expiringRow.get("passwordExpireTime"));
        assertThat(refAccount.get("lastExpireQueryFailed")).isEqualTo(Boolean.TRUE);
    }

    @Test
    @DisplayName("onlyRisk: 过滤掉等级6正常账号, 保留未校验账号")
    void onlyRiskFiltersHealthyAccounts() throws Exception {
        HostAccount normal = createAccount("10.20.1.10", "u_normal", AccountType.NORMAL);
        accountService.recordCheckResult(normal.getId(), true, null);   // SUCCESS 且无过期 = 正常
        insertProcess(normal.getId(), "10.20.1.10", "svc-normal", ProcessBusinessState.ACTIVE);

        HostAccount unchecked = createAccount("10.20.1.11", "u_unchecked", AccountType.NORMAL);
        // lastCheckResult 保持 null = 未校验 (等级5)
        insertProcess(unchecked.getId(), "10.20.1.11", "svc-unchecked", ProcessBusinessState.ACTIVE);

        List<Map<String, Object>> allRows = recordsOf(fetchData("/accounts/service-referenced?size=100"));
        assertThat(allRows).extracting(r -> ((Map<String, Object>) r.get("account")).get("id"))
                .containsExactlyInAnyOrder(normal.getId(), unchecked.getId());

        List<Map<String, Object>> riskRows = recordsOf(fetchData("/accounts/service-referenced?size=100&onlyRisk=true"));
        assertThat(riskRows).hasSize(1);
        assertThat(((Map<String, Object>) riskRows.get(0).get("account")).get("id"))
                .isEqualTo(unchecked.getId());
    }

    @Test
    @DisplayName("D3 真实数据回归锁: listServiceReferenced 含 DISABLED 账号 + 去重 + 孤儿忽略")
    void listServiceReferencedD3DedupAndOrphanIgnored() {
        Setup s = setupReferencedData();

        List<HostAccount> accounts = accountService.listServiceReferenced();
        List<String> ids = accounts.stream().map(HostAccount::getId).toList();
        assertThat(ids).contains(s.activeAcc.getId())
                .contains(s.disabledAcc.getId())                       // D3: DISABLED 主机账号仍被检出
                .doesNotContain(GHOST_ACCOUNT_ID)                       // 孤儿 id 静默忽略
                .doesNotHaveDuplicates();                               // 多服务引用同一账号 → 账号只出现一次

        // 全链路: 动态目标解析器走同一条 listServiceReferenced 分支
        List<HostAccount> resolved = targetResolver.resolveAccountTargets(TargetFilter.serviceReferenced());
        assertThat(resolved).extracting(HostAccount::getId)
                .containsExactlyInAnyOrderElementsOf(ids);
    }

    // ============== 测试数据构造 ==============

    private record Setup(HostAccount activeAcc, HostAccount disabledAcc) {}

    /** ACTIVE 主机账号(2 服务: DRAFT + ACTIVE) + DISABLED 主机账号(1 READY 服务) + 1 孤儿服务 */
    private Setup setupReferencedData() {
        HostAccount activeAcc = createAccount("10.20.0.10", "u_active", AccountType.NORMAL);
        // 先插 DRAFT 再插 ACTIVE, 验证服务端活跃优先排序
        insertProcess(activeAcc.getId(), "10.20.0.10", "svc-draft", ProcessBusinessState.DRAFT);
        insertProcess(activeAcc.getId(), "10.20.0.10", "svc-active", ProcessBusinessState.ACTIVE);

        Host disabledHost = createHost("10.20.0.11");
        disabledHost.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(disabledHost);
        HostAccount disabledAcc = createAccount("10.20.0.11", "u_disabled", AccountType.NORMAL);
        insertProcess(disabledAcc.getId(), "10.20.0.11", "svc-disabled", ProcessBusinessState.READY);

        // 孤儿: account_id 指向不存在的账号, 服务仍挂在该 host 上
        insertProcess(GHOST_ACCOUNT_ID, "10.20.0.10", "svc-orphan", ProcessBusinessState.ACTIVE);

        return new Setup(activeAcc, disabledAcc);
    }

    /** 直接 mapper 插入纳管记录 (绕过 create 的 DISABLED/账号存在性校验, 专门构造孤儿与 DISABLED 场景) */
    private ProcessManaged insertProcess(String accountId, String hostIp, String name, ProcessBusinessState state) {
        Host host = hostMapper.selectByIp(hostIp);
        ProcessManaged pm = new ProcessManaged();
        pm.setId(String.valueOf(IdWorker.getId()));
        pm.setHostId(host.getId());
        pm.setAccountId(accountId);
        pm.setName(name);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/" + name);
        pm.setMatchPatternsJson("[]");
        pm.setBusinessState(state);
        processManagedMapper.insert(pm);
        return pm;
    }

    // ============== 响应解析 ==============

    private Map<String, Object> fetchData(String url) throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.get(url))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andReturn();
        Map<String, Object> resp = JsonUtils.fromJson(result.getResponse().getContentAsString(),
                new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code")).isEqualTo(0);
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> recordsOf(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("records");
    }

    private Map<String, Object> rowOfAccount(List<Map<String, Object>> rows, String accountId) {
        return rows.stream()
                .filter(r -> accountId.equals(((Map<String, Object>) r.get("account")).get("id")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("账号未出现在服务引用页: id=" + accountId));
    }
}
