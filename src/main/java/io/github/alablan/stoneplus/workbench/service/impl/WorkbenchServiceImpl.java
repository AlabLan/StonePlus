package io.github.alablan.stoneplus.workbench.service.impl;

import io.github.alablan.stoneplus.host.dto.account.CheckStatsVO;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.task.mapper.TaskMapper;
import io.github.alablan.stoneplus.workbench.dto.WorkbenchOverviewVO;
import io.github.alablan.stoneplus.workbench.service.IWorkbenchService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;

/**
 * 工作台聚合统计实现.
 * <p>
 * 纯读聚合: 各 Mapper 一组轻量 GROUP BY, 在 Service 层组装为
 * {@link WorkbenchOverviewVO}. 时间窗口统一按 UTC 计算, 与 DB 列
 * (UtcInstantTypeHandler 写入的 UTC 字符串) 对齐.
 * <p>
 * 各 Mapper 返回的 {@code KeyCount / DayCount} 是各自接口的嵌套 record
 * (无公共父类), 统一在入口用 {@link #kc}/{@link #dc} 泛型投影为内部
 * {@link Kc}/{@link Dc}, 之后所有组装操作只依赖这两个内部类型, 避免
 * 泛型擦除导致的重载签名冲突.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class WorkbenchServiceImpl implements IWorkbenchService {

    private static final DateTimeFormatter UTC_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    /** 排行 Top N (账号密度 / 服务按主机 / 变更原因) */
    private static final int TOP_N = 5;
    /** 作业类型 Top N (任务域) */
    private static final int OP_TOP_N = 8;
    /** 趋势天数 (含今天) */
    private static final int TREND_DAYS = 7;

    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessManagedMapper processMapper;
    private final SystemdServiceMapper systemdServiceMapper;
    private final TaskMapper taskMapper;
    private final IHostAccountService accountService;

    /** 内部 (key, count) 投影 — 各 Mapper KeyCount 的统一中转 */
    private record Kc(String k, long c) {
    }

    /** 内部 (day, count) 投影 — 各 Mapper DayCount 的统一中转 */
    private record Dc(String day, long c) {
    }

    @Override
    public WorkbenchOverviewVO getOverview() {
        // 时间窗口 (UTC 字符串, 与 DB 列格式一致, 避免 Instant 隐式时区转换)
        String fromUtc = utcAtStartOfDaysAgo(TREND_DAYS - 1);
        String nowUtc = formatUtc(Instant.now());
        String plus7dUtc = formatUtc(Instant.now().plus(7, ChronoUnit.DAYS));
        String plus30dUtc = formatUtc(Instant.now().plus(30, ChronoUnit.DAYS));

        // 主机域 (状态 + 六项采集资产维度分布: 厂商 / 发行版·版本 / 架构 / 核数 / 内存 / 磁盘)
        List<Kc> hostStatus = kc(hostMapper.countGroupByStatus(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostManufacturer = kc(hostMapper.countGroupByManufacturer(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostOsVersion = kc(hostMapper.countGroupByOsVersion(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostArch = kc(hostMapper.countGroupByArch(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostCore = kc(hostMapper.countCoreBuckets(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostMemory = kc(hostMapper.countMemoryBuckets(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Kc> hostDisk = kc(hostMapper.countDiskBuckets(), HostMapper.KeyCount::k, HostMapper.KeyCount::c);
        List<Dc> hostTrend = dc(hostMapper.countCreatedByDay(fromUtc), HostMapper.DayCount::day, HostMapper.DayCount::c);

        // 账号域
        List<Kc> accountTypes = kc(accountMapper.countGroupByType(), HostAccountMapper.KeyCount::k, HostAccountMapper.KeyCount::c);
        Map<String, Object> buckets = accountMapper.countExpiryBuckets(nowUtc, plus7dUtc, plus30dUtc);
        long expired = asLong(buckets, "expired");
        long stale = asLong(buckets, "stale");
        long within7d = asLong(buckets, "within7d");
        long within30d = asLong(buckets, "within30d");
        List<Kc> topAccounts = kc(accountMapper.countTopByHostIp(TOP_N), HostAccountMapper.KeyCount::k, HostAccountMapper.KeyCount::c);
        CheckStatsVO checkStats = accountService.getCheckStats(null);

        // 服务域
        List<Kc> processStates = kc(processMapper.countGroupByState(), ProcessManagedMapper.KeyCount::k, ProcessManagedMapper.KeyCount::c);
        List<Kc> topProcessHosts = kc(processMapper.countTopByHostIp(TOP_N), ProcessManagedMapper.KeyCount::k, ProcessManagedMapper.KeyCount::c);
        List<Kc> topChangeCodes = kc(processMapper.countTopChangeCodes(TOP_N), ProcessManagedMapper.KeyCount::k, ProcessManagedMapper.KeyCount::c);

        // systemd 服务纳管域
        List<Kc> systemdStates = kc(systemdServiceMapper.countGroupByState(), SystemdServiceMapper.KeyCount::k, SystemdServiceMapper.KeyCount::c);
        List<Kc> topSystemdHosts = kc(systemdServiceMapper.countTopByHostIp(TOP_N), SystemdServiceMapper.KeyCount::k, SystemdServiceMapper.KeyCount::c);
        List<Kc> topSystemdCodes = kc(systemdServiceMapper.countTopChangeCodes(TOP_N), SystemdServiceMapper.KeyCount::k, SystemdServiceMapper.KeyCount::c);

        // 任务域
        List<Kc> taskStatus = kc(taskMapper.countGroupByStatus(), TaskMapper.KeyCount::k, TaskMapper.KeyCount::c);
        List<Kc> taskTrigger = kc(taskMapper.countGroupByTriggerType(), TaskMapper.KeyCount::k, TaskMapper.KeyCount::c);
        List<Kc> taskOp = kc(taskMapper.countGroupByOpName(OP_TOP_N), TaskMapper.KeyCount::k, TaskMapper.KeyCount::c);
        List<Dc> taskTrend = dc(taskMapper.countByDay(fromUtc), TaskMapper.DayCount::day, TaskMapper.DayCount::c);

        return new WorkbenchOverviewVO(
                new WorkbenchOverviewVO.HostSection(
                        sum(hostStatus),
                        toMap(hostStatus),
                        toMap(hostManufacturer),
                        toMap(hostOsVersion),
                        toMap(hostArch),
                        toMap(hostCore),
                        toMap(hostMemory),
                        toMap(hostDisk),
                        fillDays(toDayMap(hostTrend))),
                new WorkbenchOverviewVO.AccountSection(
                        sum(accountTypes),
                        toMap(accountTypes),
                        // KPI「7天内临期」= 可信已过期 + 7 天内, 不含 stale —— 快照陈旧的账号单列第四桶, 不当确定过期报警
                        expired + within7d,
                        checkStats,
                        new WorkbenchOverviewVO.AccountSection.ExpiryBucket(expired, stale, within7d, within30d),
                        toNameCounts(topAccounts)),
                new WorkbenchOverviewVO.ProcessSection(
                        sum(processStates),
                        toMap(processStates),
                        toNameCounts(topProcessHosts),
                        toNameCounts(topChangeCodes)),
                new WorkbenchOverviewVO.SystemdSection(
                        sum(systemdStates),
                        toMap(systemdStates),
                        toNameCounts(topSystemdHosts),
                        toNameCounts(topSystemdCodes)),
                new WorkbenchOverviewVO.TaskSection(
                        sum(taskStatus),
                        toMap(taskStatus),
                        toMap(taskTrigger),
                        toMap(taskOp),
                        fillDays(toDayMap(taskTrend)))
        );
    }

    // ============== 组装辅助 ==============

    private <T> List<Kc> kc(List<T> rows, Function<T, String> key, ToLongFunction<T> count) {
        return rows.stream().map(r -> new Kc(key.apply(r), count.applyAsLong(r))).toList();
    }

    private <T> List<Dc> dc(List<T> rows, Function<T, String> day, ToLongFunction<T> count) {
        return rows.stream().map(r -> new Dc(day.apply(r), count.applyAsLong(r))).toList();
    }

    private Map<String, Long> toMap(List<Kc> rows) {
        Map<String, Long> map = new LinkedHashMap<>();
        rows.forEach(r -> map.put(r.k(), r.c()));
        return map;
    }

    private long sum(List<Kc> rows) {
        return rows.stream().mapToLong(Kc::c).sum();
    }

    private Map<String, Long> toDayMap(List<Dc> rows) {
        Map<String, Long> map = new LinkedHashMap<>();
        rows.forEach(r -> map.put(r.day(), r.c()));
        return map;
    }

    private List<WorkbenchOverviewVO.NameCount> toNameCounts(List<Kc> rows) {
        return rows.stream().map(r -> new WorkbenchOverviewVO.NameCount(r.k(), r.c())).toList();
    }

    /** 近 {@link #TREND_DAYS} 天 (UTC, 含今天) 补零, 保证固定 7 个元素 */
    private List<WorkbenchOverviewVO.DayCount> fillDays(Map<String, Long> byDay) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return IntStream.range(0, TREND_DAYS)
                .mapToObj(i -> {
                    String day = today.minusDays((long) TREND_DAYS - 1 - i).toString();
                    return new WorkbenchOverviewVO.DayCount(day, byDay.getOrDefault(day, 0L));
                })
                .toList();
    }

    private String utcAtStartOfDaysAgo(int daysAgo) {
        return UTC_FMT.format(LocalDate.now(ZoneOffset.UTC).minusDays(daysAgo).atStartOfDay().toInstant(ZoneOffset.UTC));
    }

    private String formatUtc(Instant instant) {
        return UTC_FMT.format(instant);
    }

    /** null-safe: SUM 在 0 行匹配时返回 NULL (甚至整行 Map 为 null), 兜底 0 */
    private long asLong(Map<String, Object> row, String key) {
        if (row == null) return 0L;
        Object v = row.get(key);
        return v == null ? 0L : ((Number) v).longValue();
    }
}
