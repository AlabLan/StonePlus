package io.github.alablan.stoneplus.process.dto;

import java.time.Instant;
import java.util.List;

/**
 * 进程扩展信息快照 — process_extra_info.extra_info_json 的 JSON 形态,
 * 也是采集链路 (collector → op → ResultHandler) 的内存传递对象.
 * <p>
 * <strong>只展示, 不参与任何业务判定</strong>: 与 process_managed 身份字段
 * (fillIdentity/clearIdentity) 完全解耦, 进程离开 ACTIVE 本快照原样保留,
 * 由 {@code collectedAt} 自证数据时刻.
 * <p>
 * 三块内容:
 * <ul>
 *     <li>{@link #process} — 进程画像 (/proc/&lt;pid&gt;/status + stat + 复合微读命令)</li>
 *     <li>{@link #host} — 主机画像 (/proc/loadavg, stat, meminfo, uptime + df deployPath)</li>
 *     <li>{@link #env} — 环境变量 (key 名单脱敏 + 双保险丝截断, 见 EnvRedactor)</li>
 * </ul>
 * <p>
 * 差分派生字段 ({@code cpuPercent} / {@code fdUsagePercent} / {@code rssPercent} /
 * {@link DiffMeta}) 由 {@code ProcessDetailCollector.computeDerived} 在采集时用
 * <strong>上一次快照</strong>现算后填入 — 周期采集的累计 tick 相减即真实占用率,
 * 优于 ps pcpu 的"启动以来均值"; 间隔异常 (&gt;24h / 进程重启导致 tick 倒退) 时不落 rate.
 *
 * @author Yanglf
 */
public record ProcessDetailSnapshot(
        Instant collectedAt,
        Integer pid,
        ProcessBlock process,
        HostBlock host,
        EnvBlock env,
        DiffMeta diff
) {

    /**
     * 进程画像块.
     * <p>
     * 单字段 fail-soft: 任一来源读不到 (权限 / /proc 缺文件 / 进程恰退出) → 字段 null,
     * 前端显示"未知". {@code cpuPercent} / {@code fdUsagePercent} / {@code rssPercent}
     * 是差分派生值, 原始采集中恒 null.
     *
     * @param state       /proc/status 的 State (R/S/D/Z/T + 修饰符, 如 "Ss"; D=不可中断睡眠是卡死信号)
     * @param threads     线程数 (status Threads; stat num_threads 兜底)
     * @param vmRssKb     当前常驻内存 KB
     * @param vmSizeKb    当前虚拟内存 KB
     * @param vmHwmKb     RSS 峰值 KB (泄漏诊断: 当前 vs 峰值看回落/爬升)
     * @param vmPeakKb    虚拟内存峰值 KB
     * @param vmSwapKb    被换出到 swap 的内存 KB ("变慢是因为被换出"的直接证据)
     * @param tracerPid   正在 ptrace 本进程的 PID (0=无; 非 0 = gdb/strage attach 中)
     * @param nice        调度优先级 (stat field 19)
     * @param utimeTicks  用户态累计 CPU tick (stat field 14, 差分分母一半)
     * @param stimeTicks  内核态累计 CPU tick (stat field 15)
     * @param exe         实际执行的二进制路径 (readlink /proc/pid/exe, 内核权威值不可造假;
     *                    "(deleted)" 后缀 = 发版覆盖后未重启的铁证, 原样保留)
     * @param exeDeleted  exe 带 "(deleted)" 标记 (null=exe 未采到)
     * @param fdCount     打开 fd 数量 (ls /proc/pid/fd | wc -l; 0 视为不可读 → null)
     * @param fdLimitSoft fd 上限 soft 值 (/proc/pid/limits "Max open files"; fd 使用率分母)
     * @param fdLimitHard fd 上限 hard 值
     * @param oomScoreAdj OOM killer 调整值 (-1000~1000, 越高越先被杀)
     * @param ioReadBytes 累计真实磁盘读字节 (/proc/pid/io read_bytes; 非属主读不到 → null)
     * @param ioWriteBytes 累计真实磁盘写字节
     * @param cgroup      容器归属 (/proc/pid/cgroup, 截断 512 字符; docker/k8s 判定)
     */
    public record ProcessBlock(
            String state,
            Integer threads,
            Long vmRssKb,
            Long vmSizeKb,
            Long vmHwmKb,
            Long vmPeakKb,
            Long vmSwapKb,
            Integer tracerPid,
            Integer nice,
            Long utimeTicks,
            Long stimeTicks,
            String exe,
            Boolean exeDeleted,
            Integer fdCount,
            Long fdLimitSoft,
            Long fdLimitHard,
            Integer oomScoreAdj,
            Long ioReadBytes,
            Long ioWriteBytes,
            String cgroup,
            Double cpuPercent,
            Double fdUsagePercent,
            Double rssPercent
    ) {
    }

    /**
     * 主机画像块 — 与进程块同一条复合命令顺带采集 (多 1 次 df exec),
     * 回答"这台机现在怎么样" (与 collectHostInfo 的静态台账互补, 不重叠).
     * <p>
     * {@code memAvailableKb}: kernel 3.14+ 才有 MemAvailable (CentOS 7 = 3.10 没有) —
     * 缺失时按 {@code MemFree + Buffers + Cached} 老公式近似并置
     * {@code memAvailableApprox=true}.
     * <p>
     * {@code clkTck}: CLK_TCK (Linux 用户空间恒 100 / USER_HZ, getconf 实测落库不作硬编码)
     * — 进程 CPU 差分的分母, 跨轮可用 (本轮缺退上轮).
     */
    public record HostBlock(
            Double load1,
            Double load5,
            Double load15,
            Integer cores,
            Integer clkTck,
            CpuTicks cpuTicks,
            Double cpuPercent,
            Long memTotalKb,
            Long memFreeKb,
            Long memAvailableKb,
            Boolean memAvailableApprox,
            Long buffersKb,
            Long cachedKb,
            Long swapTotalKb,
            Long swapFreeKb,
            Long uptimeSec,
            DiskBlock disk,
            DiskBlock diskInode
    ) {
    }

    /**
     * /proc/stat 首行 cpu 聚合 tick (累计值, 供下次采集差分出主机 CPU 占用率).
     */
    public record CpuTicks(
            long user,
            long nice,
            long system,
            long idle,
            long iowait,
            long irq,
            long softirq,
            long steal
    ) {
        /** 繁忙 tick (不含 idle/iowait — iowait 属于"等 IO"而非"算不动", 差分口径固定) */
        public long busy() {
            return user + nice + system + irq + softirq + steal;
        }

        /** 总 tick */
        public long total() {
            return busy() + idle + iowait;
        }
    }

    /**
     * 磁盘/inode 用量 (df -kP / df -iP 单行解析).
     *
     * @param path       查询的部署路径 (采集入参原样回传, 不取 df 输出的挂载点 — 免解析含空格路径)
     * @param total      总量 (unit 单位)
     * @param used       已用
     * @param avail      可用
     * @param usePercent 使用百分比 (df Capacity 列去 %)
     * @param unit       "KB" (df -kP) / "inodes" (df -iP)
     */
    public record DiskBlock(
            String path,
            Long total,
            Long used,
            Long avail,
            Double usePercent,
            String unit
    ) {
    }

    /**
     * 环境变量块 — key 名单脱敏后落库 (用户定稿: 落库, 只对名单 key 打码).
     * <p>
     * 名单见 EnvRedactor; 误伤成本 = 打码 (可接受), 漏杀成本 = 明文进库 (不可接受).
     *
     * @param count     采集到的 env 条目总数 (截断前)
     * @param truncated 是否发生截断 (单值 2KB / 总量 256KB 保险丝, 见 EnvRedactor)
     * @param vars      条目列表 (key 升序排序保证输出稳定可测)
     */
    public record EnvBlock(
            Integer count,
            Boolean truncated,
            List<EnvVar> vars
    ) {
    }

    /**
     * 单条环境变量 (紧凑 key: k/v/masked/truncated — env 块是快照体积大头).
     *
     * @param masked    true = 命中敏感名单, v 恒为 "******" (不泄露长度)
     * @param truncated true = 原值超 2KB 被截断 (仅未脱敏值)
     */
    public record EnvVar(
            String k,
            String v,
            boolean masked,
            boolean truncated
    ) {
    }

    /**
     * 差分元数据.
     *
     * @param intervalSec 距上一次快照的间隔秒 (null = 首次采集)
     * @param rateValid   差分率是否可信 (false: 首次 / 间隔 &gt; 24h / tick 倒退=进程重启)
     */
    public record DiffMeta(
            Long intervalSec,
            Boolean rateValid
    ) {
    }
}
