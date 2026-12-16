package io.github.alablan.stoneplus.workbench.dto;

import io.github.alablan.stoneplus.host.dto.account.CheckStatsVO;

import java.util.List;
import java.util.Map;

/**
 * 工作台聚合统计 (GET /workbench/overview) — 全平台总体统计, 供首页五块面板展示.
 * <p>
 * 各域只返回「总量 + 分布 map」, KPI 具体值由前端从分布中取 (如
 * {@code host.statusDistribution.get("VERIFIED")}); 分布 key 为枚举 name (与 HTTP 出入参一致).
 * <p>
 * <strong>服务域 KPI 归类约定</strong> (前端按此取数, 后端不做聚合):
 * 运行中 = ACTIVE; 待处理 = READY + UNTRACKED (需要人介入: 一键可启动 / 追踪丢失);
 * 异常 = FAILED; DRAFT / STOPPED 由状态分布环形图兜底, 不进 KPI.
 *
 * @param host    主机域
 * @param account SSH账号域
 * @param process 通用进程纳管域
 * @param systemd systemd 服务纳管域
 * @param task    任务域
 * @author Yanglf
 */
public record WorkbenchOverviewVO(
        HostSection host,
        AccountSection account,
        ProcessSection process,
        SystemdSection systemd,
        TaskSection task
) {

    /**
     * 主机域: 总量 + 状态分布 + 六项采集资产维度分布 + 近 7 天新增趋势.
     * <p>
     * <strong>六个采集维度分布的 key 语义</strong> (均为原值或 ASCII 档位标识, 中文标签由前端映射):
     * <ul>
     *   <li>{@code manufacturerDistribution} — 厂商原值 (sysfs {@code sys_vendor}, 如 {@code Huawei} / {@code Inspur})</li>
     *   <li>{@code osVersionDistribution} — <b>「发行版 + 版本」组合</b> (如 {@code uos 20} / {@code centos 7} / {@code kylin V10})</li>
     *   <li>{@code archDistribution} — {@code uname -m} (如 {@code x86_64} / {@code aarch64})</li>
     *   <li>{@code coreBucketDistribution} — {@code LE16 / 17_32 / 33_48 / 49_72 / GT72}</li>
     *   <li>{@code memoryBucketDistribution} — {@code LT100G / 100_200G / 200_320G / 320_450G / GT450G}</li>
     *   <li>{@code diskBucketDistribution} — {@code LT1T / 1_10T / 10_32T / 32_64T / GT64T}</li>
     * </ul>
     * <p>
     * <strong>未采集统一落 {@code UNKNOWN} 档</strong>: 未采集主机 (status=FAILED) 的采集列全为 NULL,
     * 由 {@code HostMapper} 在 SQL 层 IFNULL 归一 (绝不能让 null key 进 JSON — Jackson 不安全).
     * 故每个分布的总和恒等于 {@code total}, 且"未采集"一档的数量 = 非 VERIFIED 主机数.
     * <p>
     * <strong>三张分桶图的档位顺序由前端固定数组决定</strong> (MySQL {@code GROUP BY} 不保证顺序,
     * 且按数量排序会丢掉"规格由小到大"的语义), 后端只保证 key 与前端档位标识逐字一致.
     */
    public record HostSection(
            long total,
            Map<String, Long> statusDistribution,
            Map<String, Long> manufacturerDistribution,
            Map<String, Long> osVersionDistribution,
            Map<String, Long> archDistribution,
            Map<String, Long> coreBucketDistribution,
            Map<String, Long> memoryBucketDistribution,
            Map<String, Long> diskBucketDistribution,
            List<DayCount> createdTrend7d
    ) {
    }

    /** SSH账号域: 总量 + 类型分布 + 7 天内临期数 + 检测结果快照 + 临期分桶 + 账号密度 Top */
    public record AccountSection(
            long total,
            Map<String, Long> typeDistribution,
            long expiringWithin7d,
            CheckStatsVO checkStats,
            ExpiryBucket expiryBuckets,
            List<NameCount> topAccountsByHost
    ) {
        /**
         * 临期分桶 (按剩余天数, password_expire_time 快照; 四者互斥, 总和 = 有过期时间的账号数).
         * <p>{@code stale} = 快照已过期但不可信 (AUTH_FAIL 或最近 EXPIRE_QUERY 失败, 密码可能被改),
         * 与列表页 D9「疑似过期(快照陈旧)」同口径。{@code expired} = 快照已过期且可信, 才是真实过期。
         */
        public record ExpiryBucket(long expired, long stale, long within7d, long within30d) {
        }
    }

    /** 服务域: 总量 + 业务状态分布 (标签维度不统计) + 按主机分布 Top + 最近变更原因 Top */
    public record ProcessSection(
            long total,
            Map<String, Long> stateDistribution,
            List<NameCount> topByHost,
            List<NameCount> topChangeCodes
    ) {
    }

    /** systemd 服务纳管域: 总量 + 6 态分布 + 按主机分布 Top + 最近变更 code Top */
    public record SystemdSection(
            long total,
            Map<String, Long> stateDistribution,
            List<NameCount> topByHost,
            List<NameCount> topChangeCodes
    ) {
    }

    /** 任务域: 总量 + 状态/触发类型/作业类型分布 + 近 7 天按日趋势 */
    public record TaskSection(
            long total,
            Map<String, Long> statusDistribution,
            Map<String, Long> triggerTypeDistribution,
            Map<String, Long> opNameDistribution,
            List<DayCount> trend7d
    ) {
    }

    /** 按日计数 (day = 'yyyy-MM-dd' UTC), 近 7 天由 Service 端补零保证 7 个元素 */
    public record DayCount(String day, long count) {
    }

    /** 通用 (name, count) 投影 (Top N 排行 / 分布等) */
    public record NameCount(String name, long count) {
    }
}
