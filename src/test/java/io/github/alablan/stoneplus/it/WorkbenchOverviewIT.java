package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /workbench/overview} 聚合统计契约.
 * <p>
 * 覆盖: 空库全 0 / 五域 (主机/账号/服务/systemd/任务) 造数后分布精确匹配 /
 * 主机采集维度的六项分布与三张分桶图的**档位边界** / 临期分桶 (过期 / 7 天内 / 7~30 天) /
 * 近 7 天趋势固定补零.
 * <p>
 * 服务 KPI 归类 (待处理 = READY+UNTRACKED 等) 由前端计算, 后端只保证分布 map 正确.
 * <p>
 * 分桶用例的造数值是<b>故意压在边界上</b>的 (16/17、102400、1024/10240/65536 等):
 * 边界取法一旦被改坏 (例如把内存的 102400 写成 65536 那种"标称值边界"), 本用例会立刻红.
 *
 * @author Yanglf
 */
class WorkbenchOverviewIT extends IntegrationTestBase {

    @Autowired
    protected ProcessManagedMapper processMapper;

    @Autowired
    protected SystemdServiceMapper systemdServiceMapper;

    @Test
    @DisplayName("overview_emptyData_zeroedSections: 空库 → 各域 total=0, 分布空, 趋势固定 7 天补零")
    void overview_emptyData_zeroedSections() throws Exception {
        MvcResult result = mockMvc.perform(get("/workbench/overview"))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> data = parseData(result);

        Map<String, Object> host = section(data, "host");
        assertThat(num(host, "total")).isZero();
        assertThat((Map<?, ?>) host.get("statusDistribution")).isEmpty();
        // 采集维度六项: 空库时应全部为空 map (而非 null)
        assertThat((Map<?, ?>) host.get("manufacturerDistribution")).isEmpty();
        assertThat((Map<?, ?>) host.get("osVersionDistribution")).isEmpty();
        assertThat((Map<?, ?>) host.get("archDistribution")).isEmpty();
        assertThat((Map<?, ?>) host.get("coreBucketDistribution")).isEmpty();
        assertThat((Map<?, ?>) host.get("memoryBucketDistribution")).isEmpty();
        assertThat((Map<?, ?>) host.get("diskBucketDistribution")).isEmpty();
        assertThat((List<?>) host.get("createdTrend7d")).hasSize(7);

        Map<String, Object> account = section(data, "account");
        assertThat(num(account, "total")).isZero();
        assertThat(num(account, "expiringWithin7d")).isZero();
        Map<String, Object> buckets = section(account, "expiryBuckets");
        assertThat(num(buckets, "expired")).isZero();
        assertThat(num(buckets, "within7d")).isZero();
        assertThat(num(buckets, "within30d")).isZero();

        Map<String, Object> process = section(data, "process");
        assertThat(num(process, "total")).isZero();
        assertThat((List<?>) process.get("topChangeCodes")).isEmpty();

        Map<String, Object> systemd = section(data, "systemd");
        assertThat(num(systemd, "total")).isZero();
        assertThat((Map<?, ?>) systemd.get("stateDistribution")).isEmpty();
        assertThat((List<?>) systemd.get("topByHost")).isEmpty();
        assertThat((List<?>) systemd.get("topChangeCodes")).isEmpty();

        Map<String, Object> task = section(data, "task");
        assertThat(num(task, "total")).isZero();
        assertThat((List<?>) task.get("trend7d")).hasSize(7);
    }

    @Test
    @DisplayName("overview_expiryStaleBucket: 快照过期但不可信(AUTH_FAIL/EXPIRE_QUERY失败)归入 stale, PASSWORD_EXPIRED 与最近查询成功仍算真实过期")
    void overview_expiryStaleBucket() throws Exception {
        Instant expired = Instant.now().minus(2, ChronoUnit.DAYS);

        // 1 可信过期: 无不可信信号 → expired
        insertAccount("10.1.0.1", "trusted", AccountType.NORMAL, expired);

        // 2 AUTH_FAIL（密码被改）→ stale
        HostAccount authFail = insertAccountReturning("10.1.0.2", "authfail", AccountType.NORMAL, expired);
        authFail.setLastCheckCategory(FailureCategory.AUTH_FAIL);
        accountMapper.updateById(authFail);

        // 3 最近 EXPIRE_QUERY 失败 → stale
        HostAccount queryFail = insertAccountReturning("10.1.0.3", "queryfail", AccountType.NORMAL, expired);
        insertCheckLog(queryFail.getId(), CheckType.EXPIRE_QUERY, CheckResult.FAILED, FailureCategory.AUTH_FAIL,
                Instant.now().minus(1, ChronoUnit.HOURS));

        // 4 PASSWORD_EXPIRED 主机实测真实过期 → expired（不降级）
        HostAccount pwExpired = insertAccountReturning("10.1.0.4", "pwexpired", AccountType.NORMAL, expired);
        pwExpired.setLastCheckCategory(FailureCategory.PASSWORD_EXPIRED);
        accountMapper.updateById(pwExpired);

        // 5 先失败后成功（最近查询成功）→ 不算 stale，仍 expired
        HostAccount recovered = insertAccountReturning("10.1.0.5", "recovered", AccountType.NORMAL, expired);
        insertCheckLog(recovered.getId(), CheckType.EXPIRE_QUERY, CheckResult.FAILED, FailureCategory.AUTH_FAIL,
                Instant.now().minus(3, ChronoUnit.HOURS));
        insertCheckLog(recovered.getId(), CheckType.EXPIRE_QUERY, CheckResult.SUCCESS, null,
                Instant.now().minus(1, ChronoUnit.HOURS));

        MvcResult result = mockMvc.perform(get("/workbench/overview"))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> data = parseData(result);
        Map<String, Object> account = section(data, "account");
        Map<String, Object> buckets = section(account, "expiryBuckets");

        // 可信过期 = trusted + pwexpired + recovered = 3; stale = authfail + queryfail = 2
        assertThat(num(buckets, "expired")).isEqualTo(3L);
        assertThat(num(buckets, "stale")).isEqualTo(2L);
        assertThat(num(buckets, "within7d")).isZero();
        assertThat(num(buckets, "within30d")).isZero();
        // KPI 7 天内临期 = 可信过期 + 7 天内, 不含 stale
        assertThat(num(account, "expiringWithin7d")).isEqualTo(3L);
    }

    @Test
    @DisplayName("overview_aggregatesAllSections: 造数后各域分布/总量/临期/采集维度分桶精确匹配")
    void overview_aggregatesAllSections() throws Exception {
        // ---- host: 8 台 VERIFIED + 1 台 FAILED(从未采集, 采集列全 NULL)
        //   核数 16/17/32/33/48/49/72/73 → LE16 / 17_32 x2 / 33_48 x2 / 49_72 x2 / GT72
        //   内存 64265/102400/460800/100/204800/327680/460799/460800
        //        → LT100G x2 / 100_200G / 200_320G / 320_450G x2 / GT450G x2
        //   磁盘 310/1023/1024/10240/32768/65536/65535/999999
        //        → LT1T x2 / 1_10T / 10_32T / 32_64T x2 / GT64T x2
        //   厂商 Huawei x4 / Inspur x2 / Yangtze Computing x2 ; 架构 x86_64 x6 / aarch64 x2
        Host h1 = createHostWithAssets("10.0.0.1", HostStatus.VERIFIED,
                "uos", "20", "x86_64", "Huawei", 16, 64_265L, 310L);
        Host h2 = createHostWithAssets("10.0.0.2", HostStatus.VERIFIED,
                "uos", "20", "x86_64", "Huawei", 17, 102_400L, 1_023L);
        createHostWithAssets("10.0.0.3", HostStatus.VERIFIED,
                "uos", "20", "x86_64", "Huawei", 32, 460_800L, 1_024L);
        createHostWithAssets("10.0.0.4", HostStatus.VERIFIED,
                "uos", "20", "x86_64", "Huawei", 33, 100L, 10_240L);
        createHostWithAssets("10.0.0.5", HostStatus.VERIFIED,
                "centos", "7", "x86_64", "Inspur", 48, 204_800L, 32_768L);
        createHostWithAssets("10.0.0.6", HostStatus.VERIFIED,
                "centos", "7", "x86_64", "Inspur", 49, 327_680L, 65_536L);
        createHostWithAssets("10.0.0.7", HostStatus.VERIFIED,
                "kylin", "V10", "aarch64", "Yangtze Computing", 72, 460_799L, 65_535L);
        createHostWithAssets("10.0.0.8", HostStatus.VERIFIED,
                "kylin", "V10", "aarch64", "Yangtze Computing", 73, 460_800L, 999_999L);
        createUncollectedHost("10.0.0.9");

        // ---- account: ROOT x2 + NORMAL x1; 1 已过期 + 1 三天内临期 + 1 40 天后
        //    (复用上面已建的主机, createHost 幂等 ⇒ 不会凭空多出 host)
        insertAccount("10.0.0.1", "root1", AccountType.ROOT, Instant.now().minus(1, ChronoUnit.DAYS));
        insertAccount("10.0.0.1", "root2", AccountType.ROOT, Instant.now().plus(3, ChronoUnit.DAYS));
        insertAccount("10.0.0.2", "normal1", AccountType.NORMAL, Instant.now().plus(40, ChronoUnit.DAYS));

        // ---- process: ACTIVE x2 (h1) + READY x1 (h2) + FAILED x1 (h2)
        insertProcess(h1.getId(), "svc-a", ProcessBusinessState.ACTIVE);
        insertProcess(h1.getId(), "svc-b", ProcessBusinessState.ACTIVE);
        insertProcess(h2.getId(), "svc-c", ProcessBusinessState.READY);
        insertProcess(h2.getId(), "svc-d", ProcessBusinessState.FAILED);

        // ---- systemd: RUNNING x2 (h1) + FAILED x1 (h2)
        insertSystemdService(h1.getId(), "nginx.service", SystemdServiceState.RUNNING);
        insertSystemdService(h1.getId(), "redis.service", SystemdServiceState.RUNNING);
        insertSystemdService(h2.getId(), "postgres.service", SystemdServiceState.FAILED);

        // ---- task: SUCCESS x3 (MANUAL: checkSsh x2 + collectHostInfo x1) + FAILED x1 (SCHEDULED: collectHostInfo)
        insertTask(TaskStatus.SUCCESS, TaskTriggerType.MANUAL, "checkSsh");
        insertTask(TaskStatus.SUCCESS, TaskTriggerType.MANUAL, "checkSsh");
        insertTask(TaskStatus.SUCCESS, TaskTriggerType.MANUAL, "collectHostInfo");
        insertTask(TaskStatus.FAILED, TaskTriggerType.SCHEDULED, "collectHostInfo");

        MvcResult result = mockMvc.perform(get("/workbench/overview"))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> data = parseData(result);

        // ---- 主机域: 总量与状态
        Map<String, Object> host = section(data, "host");
        assertThat(num(host, "total")).isEqualTo(9L);
        assertThat(mapNum(host, "statusDistribution", "VERIFIED")).isEqualTo(8L);
        assertThat(mapNum(host, "statusDistribution", "FAILED")).isEqualTo(1L);

        // ---- 主机域: 厂商分布 (未采集落 UNKNOWN 档, 而不丢组)
        assertThat(mapNum(host, "manufacturerDistribution", "Huawei")).isEqualTo(4L);
        assertThat(mapNum(host, "manufacturerDistribution", "Inspur")).isEqualTo(2L);
        assertThat(mapNum(host, "manufacturerDistribution", "Yangtze Computing")).isEqualTo(2L);
        assertThat(mapNum(host, "manufacturerDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 主机域: 发行版·版本组合 (key 是组合名, 不是单独的发行版或版本)
        assertThat(mapNum(host, "osVersionDistribution", "uos 20")).isEqualTo(4L);
        assertThat(mapNum(host, "osVersionDistribution", "centos 7")).isEqualTo(2L);
        assertThat(mapNum(host, "osVersionDistribution", "kylin V10")).isEqualTo(2L);
        assertThat(mapNum(host, "osVersionDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 主机域: CPU 架构
        assertThat(mapNum(host, "archDistribution", "x86_64")).isEqualTo(6L);
        assertThat(mapNum(host, "archDistribution", "aarch64")).isEqualTo(2L);
        assertThat(mapNum(host, "archDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 主机域: 核数分桶 (边界 16↔17 / 32↔33 / 48↔49 / 72↔73 各自归位)
        assertThat(mapNum(host, "coreBucketDistribution", "LE16")).isEqualTo(1L);
        assertThat(mapNum(host, "coreBucketDistribution", "17_32")).isEqualTo(2L);
        assertThat(mapNum(host, "coreBucketDistribution", "33_48")).isEqualTo(2L);
        assertThat(mapNum(host, "coreBucketDistribution", "49_72")).isEqualTo(2L);
        assertThat(mapNum(host, "coreBucketDistribution", "GT72")).isEqualTo(1L);
        assertThat(mapNum(host, "coreBucketDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 主机域: 内存分桶 (单位 MB; 边界 102400 / 204800 / 327680 / 460800 取"含下界")
        assertThat(mapNum(host, "memoryBucketDistribution", "LT100G")).isEqualTo(2L);
        assertThat(mapNum(host, "memoryBucketDistribution", "100_200G")).isEqualTo(1L);
        assertThat(mapNum(host, "memoryBucketDistribution", "200_320G")).isEqualTo(1L);
        assertThat(mapNum(host, "memoryBucketDistribution", "320_450G")).isEqualTo(2L);
        assertThat(mapNum(host, "memoryBucketDistribution", "GT450G")).isEqualTo(2L);
        assertThat(mapNum(host, "memoryBucketDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 主机域: 磁盘分桶 (单位 GB; 边界 1024 / 10240 / 32768 / 65536)
        assertThat(mapNum(host, "diskBucketDistribution", "LT1T")).isEqualTo(2L);
        assertThat(mapNum(host, "diskBucketDistribution", "1_10T")).isEqualTo(1L);
        assertThat(mapNum(host, "diskBucketDistribution", "10_32T")).isEqualTo(1L);
        assertThat(mapNum(host, "diskBucketDistribution", "32_64T")).isEqualTo(2L);
        assertThat(mapNum(host, "diskBucketDistribution", "GT64T")).isEqualTo(2L);
        assertThat(mapNum(host, "diskBucketDistribution", "UNKNOWN")).isEqualTo(1L);

        // ---- 账号域: expiringWithin7d = 已过期 1 + 3 天内 1 = 2
        Map<String, Object> account = section(data, "account");
        assertThat(num(account, "total")).isEqualTo(3L);
        assertThat(mapNum(account, "typeDistribution", "ROOT")).isEqualTo(2L);
        assertThat(mapNum(account, "typeDistribution", "NORMAL")).isEqualTo(1L);
        assertThat(num(account, "expiringWithin7d")).isEqualTo(2L);
        Map<String, Object> buckets = section(account, "expiryBuckets");
        assertThat(num(buckets, "expired")).isEqualTo(1L);
        assertThat(num(buckets, "stale")).isZero(); // 这三个账号都没有不可信信号
        assertThat(num(buckets, "within7d")).isEqualTo(1L);
        assertThat(num(buckets, "within30d")).isZero();

        // ---- 服务域
        Map<String, Object> process = section(data, "process");
        assertThat(num(process, "total")).isEqualTo(4L);
        assertThat(mapNum(process, "stateDistribution", "ACTIVE")).isEqualTo(2L);
        assertThat(mapNum(process, "stateDistribution", "READY")).isEqualTo(1L);
        assertThat(mapNum(process, "stateDistribution", "FAILED")).isEqualTo(1L);
        // topByHost: h1 聚合 2 台 (svc-a/b), h2 聚合 2 台 (svc-c/d)
        assertThat((List<?>) process.get("topByHost")).hasSize(2);

        // ---- systemd 服务纳管域
        Map<String, Object> systemd = section(data, "systemd");
        assertThat(num(systemd, "total")).isEqualTo(3L);
        assertThat(mapNum(systemd, "stateDistribution", "RUNNING")).isEqualTo(2L);
        assertThat(mapNum(systemd, "stateDistribution", "FAILED")).isEqualTo(1L);
        assertThat((List<?>) systemd.get("topByHost")).hasSize(2);

        // ---- 任务域
        Map<String, Object> task = section(data, "task");
        assertThat(num(task, "total")).isEqualTo(4L);
        assertThat(mapNum(task, "statusDistribution", "SUCCESS")).isEqualTo(3L);
        assertThat(mapNum(task, "statusDistribution", "FAILED")).isEqualTo(1L);
        assertThat(mapNum(task, "triggerTypeDistribution", "MANUAL")).isEqualTo(3L);
        assertThat(mapNum(task, "triggerTypeDistribution", "SCHEDULED")).isEqualTo(1L);
        assertThat(mapNum(task, "opNameDistribution", "checkSsh")).isEqualTo(2L);
        assertThat(mapNum(task, "opNameDistribution", "collectHostInfo")).isEqualTo(2L);
    }

    // ============== 测试数据构造 ==============

    /**
     * 造一台带采集资产的主机.
     * <p>
     * 采集列全部显式传入: MyBatis-Plus 默认 {@code updateStrategy=NOT_NULL}, 传 null 即"该列不动"
     * (新建时本来就是 NULL), 所以"未采集主机"可以直接用 {@link #createUncollectedHost} 构造.
     * {@code os_type} 不再传参 —— 工作台已不再统计它 (那张图统计的是恒为 "Linux" 的默认值, 无信息量).
     */
    private Host createHostWithAssets(String ip, HostStatus status,
                                      String osDistribution, String osVersion, String arch, String manufacturer,
                                      Integer logicalCores, Long memoryMb, Long diskGb) {
        Host host = createHost(ip);
        host.setStatus(status);
        host.setOsDistribution(osDistribution);
        host.setOsVersion(osVersion);
        host.setArch(arch);
        host.setManufacturer(manufacturer);
        host.setCpuLogicalCores(logicalCores);
        host.setMemoryTotalMb(memoryMb);
        host.setDiskTotalGb(diskGb);
        hostMapper.updateById(host);
        return host;
    }

    /** 造一台"从未采集成功"的主机 (status=FAILED, 全部采集列为 NULL) → 六项分布统一落 UNKNOWN 档 */
    private Host createUncollectedHost(String ip) {
        return createHostWithAssets(ip, HostStatus.FAILED, null, null, null, null, null, null, null);
    }

    private void insertAccount(String ip, String username, AccountType type, Instant expire) {
        insertAccountReturning(ip, username, type, expire);
    }

    private HostAccount insertAccountReturning(String ip, String username, AccountType type, Instant expire) {
        Host host = createHost(ip);
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(ip);
        acc.setUsername(username);
        acc.setPassword("encrypted-placeholder");
        acc.setAccountType(type);
        acc.setPasswordExpireTime(expire);
        accountMapper.insert(acc);
        return acc;
    }

    private void insertCheckLog(String accountId, CheckType type, CheckResult result,
                                FailureCategory category, Instant checkTime) {
        HostAccountCheckLog log = new HostAccountCheckLog();
        log.setAccountId(accountId);
        log.setCheckType(type);
        log.setResult(result);
        log.setCategory(category);
        log.setCheckTime(checkTime);
        checkLogMapper.insert(log);
    }

    private void insertProcess(String hostId, String name, ProcessBusinessState state) {
        ProcessManaged p = new ProcessManaged();
        p.setId(String.valueOf(IdWorker.getId()));
        p.setHostId(hostId);
        p.setAccountId(String.valueOf(IdWorker.getId())); // account_id 列 NOT NULL 无默认值, 测试占位 (无 FK)
        p.setName(name);
        p.setEntryMode(io.github.alablan.stoneplus.process.entity.ProcessEntryMode.RUNNING); // entry_mode NOT NULL
        p.setDeployPath("/opt/test"); // deploy_path NOT NULL
        p.setMatchPatternsJson("[]"); // match_patterns NOT NULL
        p.setBusinessState(state);
        processMapper.insert(p);
    }

    private void insertSystemdService(String hostId, String unitName, SystemdServiceState state) {
        SystemdService s = new SystemdService();
        s.setId(String.valueOf(IdWorker.getId()));
        s.setHostId(hostId);
        s.setAccountId(String.valueOf(IdWorker.getId()));
        s.setUnitName(unitName);
        s.setEntryMode(SystemdEntryMode.EXISTING);
        s.setServiceState(state);
        systemdServiceMapper.insert(s);
    }

    private void insertTask(TaskStatus status, TaskTriggerType trigger, String opName) {
        Task t = new Task();
        t.setId(String.valueOf(IdWorker.getId()));
        t.setStatus(status);
        t.setTriggerType(trigger);
        t.setOpName(opName);
        t.setConfigJson("{}"); // config_json NOT NULL
        taskMapper.insert(t);
    }

    // ============== 解析辅助 ==============

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseData(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        Map<String, Object> resp = JsonUtils.fromJson(body, new TypeReference<Map<String, Object>>() {});
        assertThat(resp).isNotNull();
        assertThat(resp.get("code")).isEqualTo(0);
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> section(Map<String, Object> data, String key) {
        return (Map<String, Object>) data.get(key);
    }

    private long num(Map<String, Object> map, String key) {
        Object v = map.get(key);
        return v == null ? 0L : ((Number) v).longValue();
    }

    /** 嵌套分布 map 取数 (JSON 数字可能是 Integer/Long, 统一转 long) */
    private long mapNum(Map<String, Object> map, String mapKey, String entryKey) {
        Object v = ((Map<?, ?>) map.get(mapKey)).get(entryKey);
        return v == null ? 0L : ((Number) v).longValue();
    }
}
