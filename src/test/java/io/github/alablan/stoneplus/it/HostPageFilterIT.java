package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.dto.host.HostFilterOptionsVO;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 主机分页筛选 IT —— 关键字范围 / 状态组合 / 资产档位筛选 (2026-09-21)。
 *
 * <h2>为什么要单独一个类</h2>
 * {@code HostServiceImpl.page} 此前没有测试, 而它恰好藏了一个静默错位的 bug:
 * 多字段 OR 未包 {@code and()} ⇒ 生成 {@code (ip LIKE ? OR hostname LIKE ? AND status = ?)},
 * SQL 的 AND 优先级把状态筛选吃掉了 —— 只有"关键字 + 状态"同时用时才暴露, 单看任一条件都正常。
 * 本类第一条用例就是这条回归锁。
 *
 * <h2>档位用例为什么要卡边界值</h2>
 * 档位边界是"取在实测值空隙里"而不是标称规格值 (见 {@code HostBucketSql} javadoc), 且这段 CASE
 * 表达式现在被工作台分桶与列表筛选<b>共用</b>。因此用例刻意压在边界上
 * ({@code 102400} / {@code 1024} / {@code 16} / {@code 64265} 等): 要么边界被改回标称值、
 * 要么两处各写一份漂移开, 都会立刻红。
 *
 * @author Yanglf
 */
class HostPageFilterIT extends IntegrationTestBase {

    // ============== 回归锁: 多字段 OR 与 status 必须 AND 组合 ==============

    @Test
    @DisplayName("page: 关键字 + 状态必须 AND 组合 —— 多字段 OR 未包 and() 时状态筛选会被 SQL 优先级吃掉")
    void keywordAndStatusCombineWithAnd() {
        // 两台 IP 前缀相同 (关键字都能命中), 但状态不同
        seed("10.20.1.1", "x86_64", "centos", "7", 32, 64265L, 3798L);
        Host failed = createHost("10.20.1.2");
        failed.setStatus(HostStatus.FAILED);
        hostMapper.updateById(failed);

        // 只按关键字 -> 两台
        assertThat(query("10.20.1", null, null, null, null).total()).isEqualTo(2);

        // 关键字 + 状态 -> 只剩 VERIFIED 那一台 (bug 未修时这里会返回 2, 因为
        // 第二个 hostname 分支的 AND 只作用于 hostname, IP 命中就无条件放行)
        PageResult<Host> verified = query("10.20.1", HostStatus.VERIFIED, null, null, null);
        assertThat(verified.total()).isEqualTo(1);
        assertThat(verified.records()).extracting(Host::getIp).containsExactly("10.20.1.1");

        assertThat(query("10.20.1", HostStatus.FAILED, null, null, null)
                .records()).extracting(Host::getIp).containsExactly("10.20.1.2");
    }

    @Test
    @DisplayName("page: 关键字命中主机名分支时状态筛选同样生效 (回归另一侧)")
    void keywordHostnameBranchAlsoRespectsStatus() {
        Host h1 = seed("10.21.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        h1.setHostname("web-01");
        hostMapper.updateById(h1);

        Host h2 = createHost("10.21.1.2");
        h2.setHostname("web-02");
        h2.setStatus(HostStatus.FAILED);
        hostMapper.updateById(h2);

        assertThat(query("web-", HostStatus.VERIFIED, null, null, null).total()).isEqualTo(1);
    }

    // ============== 关键字范围扩展到架构 / 发行版 / 版本 ==============

    @Test
    @DisplayName("keyword: 同时匹配 ip / hostname / 架构 / 发行版 / 版本")
    void keywordMatchesArchAndOsFields() {
        seed("10.22.1.1", "aarch64", "kylin", "V10", 16, 64265L, 1000L);
        seed("10.22.1.2", "x86_64", "centos", "7", 32, 127989L, 7450L);

        assertThat(query("aarch64", null, null, null, null).records())
                .extracting(Host::getIp).containsExactly("10.22.1.1");
        assertThat(query("kylin", null, null, null, null).records())
                .extracting(Host::getIp).containsExactly("10.22.1.1");
        assertThat(query("V10", null, null, null, null).records())
                .extracting(Host::getIp).containsExactly("10.22.1.1");
        assertThat(query("x86_64", null, null, null, null).records())
                .extracting(Host::getIp).containsExactly("10.22.1.2");
    }

    // ============== CPU 逻辑核档位 ==============

    @Test
    @DisplayName("cpuBucket: 档位边界压在实测值域上 (16/17/32/33/73)")
    void cpuBucketBoundaries() {
        seed("10.23.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        seed("10.23.1.2", "x86_64", "centos", "7", 17, 64265L, 1000L);
        seed("10.23.1.3", "x86_64", "centos", "7", 32, 64265L, 1000L);
        seed("10.23.1.4", "x86_64", "centos", "7", 33, 64265L, 1000L);
        seed("10.23.1.5", "x86_64", "centos", "7", 73, 64265L, 1000L);

        assertThat(query(null, null, "LE16", null, null).total()).isEqualTo(1);
        assertThat(query(null, null, "17_32", null, null).total()).isEqualTo(2);
        assertThat(query(null, null, "33_48", null, null).total()).isEqualTo(1);
        assertThat(query(null, null, "49_72", null, null).total()).isZero();
        assertThat(query(null, null, "GT72", null, null).total()).isEqualTo(1);
    }

    @Test
    @DisplayName("cpuBucket: 用逻辑核而非物理核 —— 物理核不同不影响同档归属")
    void cpuBucketUsesLogicalCoresNotPhysical() {
        // 逻辑核都是 32 (同档), 物理核一个 8 一个 16
        Host h1 = seed("10.24.1.1", "x86_64", "centos", "7", 32, 64265L, 1000L);
        h1.setCpuPhysicalCores(8);
        hostMapper.updateById(h1);
        Host h2 = seed("10.24.1.2", "x86_64", "centos", "7", 32, 64265L, 1000L);
        h2.setCpuPhysicalCores(16);
        hostMapper.updateById(h2);

        assertThat(query(null, null, "17_32", null, null).total()).isEqualTo(2);
        // 物理核 8 本可归到 LE16 的旧语义, 现在不应命中
        assertThat(query(null, null, "LE16", null, null).total()).isZero();
    }

    // ============== 内存档位 ==============

    @Test
    @DisplayName("memoryBucket: 边界 102400 属下一档, 64265 (64G 实测值) 仍属 <100G")
    void memoryBucketBoundaries() {
        seed("10.25.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        seed("10.25.1.2", "x86_64", "centos", "7", 16, 102399L, 1000L);
        seed("10.25.1.3", "x86_64", "centos", "7", 16, 102400L, 1000L);
        seed("10.25.1.4", "x86_64", "centos", "7", 16, 127989L, 1000L);

        assertThat(query(null, null, null, "LT100G", null).total()).isEqualTo(2);
        assertThat(query(null, null, null, "100_200G", null).total()).isEqualTo(2);
        assertThat(query(null, null, null, "200_320G", null).total()).isZero();
    }

    // ============== 磁盘档位 ==============

    @Test
    @DisplayName("diskBucket: 1T 档边界取 10240 而非 8192 —— 8T 盘实测 7450 属 1_10T")
    void diskBucketBoundaries() {
        seed("10.26.1.1", "x86_64", "centos", "7", 16, 64265L, 1023L);
        seed("10.26.1.2", "x86_64", "centos", "7", 16, 64265L, 1024L);
        seed("10.26.1.3", "x86_64", "centos", "7", 16, 64265L, 7450L);
        seed("10.26.1.4", "x86_64", "centos", "7", 16, 64265L, 10240L);
        seed("10.26.1.5", "x86_64", "centos", "7", 16, 64265L, 32768L);

        assertThat(query(null, null, null, null, "LT1T").records())
                .extracting(Host::getIp).containsExactly("10.26.1.1");
        assertThat(query(null, null, null, null, "1_10T").total()).isEqualTo(2);
        assertThat(query(null, null, null, null, "10_32T").total()).isEqualTo(1);
        assertThat(query(null, null, null, null, "32_64T").total()).isEqualTo(1);
        assertThat(query(null, null, null, null, "GT64T").total()).isZero();
    }

    // ============== UNKNOWN 档 = 只看未采集 ==============

    @Test
    @DisplayName("bucket UNKNOWN: 未采集主机 (资产列全 NULL) 自成一档, 不是漏数据")
    void unknownBucketSelectsUncollectedOnly() {
        seed("10.27.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        createHost("10.27.1.2"); // 未采集: 资产列全 NULL

        assertThat(query(null, null, "UNKNOWN", null, null).records())
                .extracting(Host::getIp).containsExactly("10.27.1.2");
        assertThat(query(null, null, null, "UNKNOWN", null).total()).isEqualTo(1);
        assertThat(query(null, null, null, null, "UNKNOWN").total()).isEqualTo(1);
    }

    // ============== 组合与兜底 ==============

    @Test
    @DisplayName("page: 关键字 + 状态 + 档位三者叠加")
    void keywordStatusAndBucketCombine() {
        seed("10.28.1.1", "x86_64", "centos", "7", 32, 127989L, 1000L);
        seed("10.28.1.2", "x86_64", "centos", "7", 32, 64265L, 1000L);
        seed("10.28.1.3", "aarch64", "kylin", "V10", 32, 127989L, 1000L);

        PageResult<Host> r = query("x86_64", HostStatus.VERIFIED, "17_32", "100_200G", null);
        assertThat(r.records()).extracting(Host::getIp).containsExactly("10.28.1.1");
    }

    @Test
    @DisplayName("bucket: 非法档位 key 命中空集而不是报错")
    void invalidBucketKeyYieldsEmptyPage() {
        seed("10.29.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);

        assertThat(query(null, null, "NOT_A_BUCKET", null, null).total()).isZero();
        assertThat(query(null, null, null, null, null).total()).isEqualTo(1);
    }

    // ============== 架构 / 发行版精确筛选 (下拉入口, 与 keyword 模糊匹配并存) ==============

    @Test
    @DisplayName("arch: 精确等值筛选 (下拉语义), 不做模糊匹配")
    void archFilterIsExactMatch() {
        seed("10.30.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        seed("10.30.1.2", "aarch64", "kylin", "V10", 16, 64265L, 1000L);
        seed("10.30.1.3", "x86_64", "uos", "20", 16, 64265L, 1000L);

        assertThat(query(null, null, null, null, null, "x86_64", null, null).total()).isEqualTo(2);
        assertThat(query(null, null, null, null, null, "aarch64", null, null).records())
                .extracting(Host::getIp).containsExactly("10.30.1.2");
        // 精确匹配: 传 "x86" 不该命中 x86_64 —— 这是与 keyword 模糊匹配刻意的分工
        assertThat(query(null, null, null, null, null, "x86", null, null).total()).isZero();
    }

    @Test
    @DisplayName("osDistribution + osVersion: 成对筛出 'uos 20' 组合; 组合不匹配是空集而非被忽略")
    void osVersionFilterCombinesTwoColumns() {
        seed("10.31.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        seed("10.31.1.2", "x86_64", "uos", "20", 16, 64265L, 1000L);
        seed("10.31.1.3", "aarch64", "kylin", "V10", 16, 64265L, 1000L);

        assertThat(query(null, null, null, null, null, null, "uos", "20").records())
                .extracting(Host::getIp).containsExactly("10.31.1.2");
        // 只传发行版 -> 该发行版全部 (给"发行版升级过渡期, 7 和 8 一起看"留口子)
        assertThat(query(null, null, null, null, null, null, "centos", null).total()).isEqualTo(1);
        // 组合在库里不存在 -> 空集
        assertThat(query(null, null, null, null, null, null, "uos", "7").total()).isZero();
    }

    @Test
    @DisplayName("filterOptions: 只给库里真实存在的取值 —— NULL / 半有半无 / 未采集都不出现")
    void filterOptionsExcludeNulls() {
        seed("10.32.1.1", "x86_64", "centos", "7", 16, 64265L, 1000L);
        seed("10.32.1.2", "aarch64", "uos", "20", 16, 64265L, 1000L);
        seed("10.32.1.3", "x86_64", "centos", "7", 16, 64265L, 1000L); // 与第一台同值 -> 去重
        createHost("10.32.1.4");                                       // 未采集: 全 NULL
        Host half = createHost("10.32.1.5");                           // 半有半无: 有发行版没版本
        half.setOsDistribution("kylin");
        hostMapper.updateById(half);

        HostFilterOptionsVO options = hostService.filterOptions();

        assertThat(options.arch()).containsExactly("aarch64", "x86_64");
        assertThat(options.osVersions())
                .extracting(HostFilterOptionsVO.OsVersion::distribution)
                .containsExactly("centos", "uos");
        // 半有半无的 kylin 不能作为候选项 —— 否则用户选了会得到空页
        assertThat(options.osVersions())
                .extracting(HostFilterOptionsVO.OsVersion::distribution)
                .doesNotContain("kylin");
    }

    @Test
    @DisplayName("filterOptions: 空库返回空列表而不是报错")
    void filterOptionsOnEmptyDb() {
        HostFilterOptionsVO options = hostService.filterOptions();
        assertThat(options.arch()).isEmpty();
        assertThat(options.osVersions()).isEmpty();
    }

    // ============== helpers ==============

    /**
     * 造一台"已采集"主机: 资产字段写入 + 状态置 VERIFIED。
     * <p>
     * 传 null 的字段保持 NULL (MyBatis-Plus 默认 NOT_NULL 策略下 null 不进 SET 子句), 因此
     * 需要"未采集"主机时直接 {@code createHost(ip)} 即可。
     */
    private Host seed(String ip, String arch, String distribution, String version,
                      Integer logicalCores, Long memoryMb, Long diskGb) {
        Host h = createHost(ip);
        h.setArch(arch);
        h.setOsDistribution(distribution);
        h.setOsVersion(version);
        h.setCpuLogicalCores(logicalCores);
        h.setMemoryTotalMb(memoryMb);
        h.setDiskTotalGb(diskGb);
        h.setStatus(HostStatus.VERIFIED);
        hostMapper.updateById(h);
        return h;
    }

    /** 走真实 Service 分页入口 (不 mock, 直接验 SQL 行为)。 */
    private PageResult<Host> query(String keyword, HostStatus status,
                                   String cpuBucket, String memoryBucket, String diskBucket) {
        return query(keyword, status, cpuBucket, memoryBucket, diskBucket, null, null, null);
    }

    /** 同上, 额外带架构 / 发行版 / 版本精确筛选。 */
    private PageResult<Host> query(String keyword, HostStatus status,
                                   String cpuBucket, String memoryBucket, String diskBucket,
                                   String arch, String osDistribution, String osVersion) {
        return hostService.page(PageQuery.of(1, 50), keyword, null, status, null,
                cpuBucket, memoryBucket, diskBucket, arch, osDistribution, osVersion);
    }
}
