package io.github.alablan.stoneplus.process.command;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.CpuTicks;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.DiskBlock;

import java.util.regex.Pattern;

/**
 * 进程扩展信息采集 SSH 命令构造器 (processDetailCollect op / collect-detail 同步端点共用).
 * <p>
 * 详见 {@link ProcessMatchCommandBuilder} 同款哲学 — 全部命令字面量集中本类, 便于单测.
 * 与探活/匹配链路 <strong>零接触</strong>: 本类只服务展示级采集, 不参与任何业务判定.
 *
 * <h2>选型: /proc 直读而非 ps (2026-11-28 定稿)</h2>
 * ps 本身就是 userspace 读 /proc — 直读少一层格式化, 解析确定性高一个量级
 * (procps 空格对齐 / ETIME 从右猜 / cwd 显示 '-' 的坑 parseCandidates 全踩过),
 * 且 /proc 文件任何 Linux 必然存在 (精简镜像可能没有完整 procps).
 * 全部命令都是单 PID 固定尺寸微读, 5s probe 预算下负载免疫.
 *
 * <h2>命令形态 (单 PID 3 次 exec)</h2>
 * <ol>
 *     <li>{@link #buildProcInfoCommand} — {@code cat /proc/P/stat /proc/P/status}:
 *     status 是 {@code KEY:\tVALUE} 行, stat 是单行定长字段 (comm 含空格 → 取最后一个
 *     {@code )} 之后的内容再切分, 内核文档行为)</li>
 *     <li>{@link #buildCompositeCommand} — printf 逐行 {@code K=V} 输出全部微读 +
 *     主机画像 (值可含空格, 逐行前缀解析; IO/MEMINFO/CGROUP 多行 {@code tr '\n' ';'} 压行)</li>
 *     <li>{@link #buildEnvCommand} — {@code cat /proc/P/environ | tr '\0' '\n'},
 *     解析+脱敏在 {@code EnvRedactor}</li>
 * </ol>
 *
 * <h2>失败语义</h2>
 * 每个子命令都 {@code 2>/dev/null} + 容忍空输出 — 任一文件读不到 (权限 / 进程恰退出 /
 * 极简镜像缺 getconf) → 对应字段留 null (解析层 fail-soft), 整条命令永不抛.
 *
 * @author Yanglf
 */
public final class ProcessDetailCommandBuilder {

    /** stat 行识别: {@code 1234 (java) S 1 ...} — 行首 pid + 空格 + 括号 comm */
    private static final Pattern STAT_LINE = Pattern.compile("^\\d+\\s+\\(");

    private ProcessDetailCommandBuilder() {
        // 静态工具类
    }

    // ============== 命令构造 ==============

    /**
     * 进程 status + stat 一次性读取 — {@code cat /proc/P/stat /proc/P/status}.
     * <p>
     * 单条 cat 两文件: 任一缺失 (进程恰退出) cat 输出另一个并退非零 — 解析按行形态
     * (stat 行 {@code ^\d+ (} / status 行含 {@code :}) 识别, 不依赖两者都成功.
     */
    public static String buildProcInfoCommand(int pid) {
        return "cat /proc/" + pid + "/stat /proc/" + pid + "/status 2>/dev/null";
    }

    /**
     * 复合微读命令 (进程画像残余字段 + 全部主机画像) — printf 逐行 {@code K=V}.
     * <p>
     * 逐行而非空格分隔: EXE/CGROUP/DF 的值可含空格, 行前缀解析不受影响;
     * 多行输出 (IO/MEMINFO/CGROUP) 压成 {@code ;} 分隔单行.
     * <p>
     * 子命令明细:
     * <ul>
     *     <li>EXE {@code readlink /proc/P/exe} — "(deleted)" 后缀 = 发版未重启铁证</li>
     *     <li>FD {@code ls /proc/P/fd | wc -l} — 0 视为不可读 (进程至少有 std 三个 fd)</li>
     *     <li>IO {@code grep -E '^(read_bytes|write_bytes)' /proc/P/io} — 真实磁盘字节
     *     (非 rchar/wchar 缓存量); cancelled_write_bytes 以 c 开头不匹配锚定</li>
     *     <li>LIMITS {@code grep 'open files' /proc/P/limits} — 末三列 soft/hard/units</li>
     *     <li>CLK/PAGE/CORES {@code getconf} — CLK_TCK/PAGESIZE 不硬编码 (64K page 内核存在);
     *     CORES 缺 getconf 的极简镜像 fallback nproc</li>
     *     <li>CPUSTAT {@code grep '^cpu ' /proc/stat} — 首行聚合 (cpu0/cpu1 不匹配锚定)</li>
     *     <li>MEMINFO 7 个 key 白名单 — MemAvailable 缺失 (kernel 3.10) 由解析层近似</li>
     *     <li>DF/DF_I POSIX 格式 {@code -kP/-iP} 取 tail -1 — 跨发行版列宽稳定</li>
     * </ul>
     *
     * @param deployPath 部署路径 (CRUD 层已校验无空格/元字符, 单引号包裹为纵深防御)
     */
    public static String buildCompositeCommand(int pid, String deployPath) {
        String path = deployPath == null ? "/" : deployPath;
        return "printf 'EXE=%s\\nFD=%s\\nOOM=%s\\nIO=%s\\nLIMITS=%s\\nCGROUP=%s\\n"
                + "CLK=%s\\nPAGE=%s\\nCORES=%s\\nLOAD=%s\\nCPUSTAT=%s\\nMEMINFO=%s\\n"
                + "UPTIME=%s\\nDF=%s\\nDF_I=%s\\n' "
                + "\"$(readlink /proc/" + pid + "/exe 2>/dev/null)\" "
                + "\"$(ls /proc/" + pid + "/fd 2>/dev/null | wc -l | tr -d ' ')\" "
                + "\"$(cat /proc/" + pid + "/oom_score_adj 2>/dev/null | tr -d ' ')\" "
                + "\"$(cat /proc/" + pid + "/io 2>/dev/null"
                + " | grep -E '^(read_bytes|write_bytes)' | tr -s ' \\t' ' ' | tr '\\n' ';')\" "
                + "\"$(grep 'open files' /proc/" + pid + "/limits 2>/dev/null | tr -s ' \\t' ' ')\" "
                + "\"$(cat /proc/" + pid + "/cgroup 2>/dev/null | tr '\\n' ';' | head -c 512)\" "
                + "\"$(getconf CLK_TCK 2>/dev/null)\" "
                + "\"$(getconf PAGESIZE 2>/dev/null)\" "
                + "\"$(getconf _NPROCESSORS_ONLN 2>/dev/null || nproc 2>/dev/null)\" "
                + "\"$(cat /proc/loadavg 2>/dev/null | tr -s ' \\t' ' ')\" "
                + "\"$(grep '^cpu ' /proc/stat 2>/dev/null | tr -s ' ')\" "
                + "\"$(grep -E '^(MemTotal|MemFree|MemAvailable|Buffers|Cached|SwapTotal|SwapFree):'"
                + " /proc/meminfo 2>/dev/null | tr -s ' \\t' ' ' | tr '\\n' ';')\" "
                + "\"$(cat /proc/uptime 2>/dev/null)\" "
                + "\"$(df -kP '" + path + "' 2>/dev/null | tail -1 | tr -s ' \\t' ' ')\" "
                + "\"$(df -iP '" + path + "' 2>/dev/null | tail -1 | tr -s ' \\t' ' ')\"";
    }

    /**
     * 环境变量读取 — {@code cat /proc/P/environ | tr '\0' '\n'}.
     * <p>
     * tr 转行而非原样传 \0: 与 cmdline 采集的 {@code tr '\0' ' '} 同款传输侧处理惯例.
     * value 含换行的多行变量会被拆行 (首段认领, 尾段无 {@code =} 被跳过) — 仅展示可接受,
     * 见 EnvRedactor javadoc.
     */
    public static String buildEnvCommand(int pid) {
        return "cat /proc/" + pid + "/environ 2>/dev/null | tr '\\0' '\\n'";
    }

    // ============== 解析: stat + status ==============

    /**
     * proc 信息解析结果 (status 优先, stat 兜底: 任一来源读不到该字段 → null).
     *
     * @param state     status State 全文 (如 "S (sleeping)"; stat 兜底时是紧凑形式 "S")
     * @param threads   线程数
     * @param tracerPid ptrace 附着者 PID (0=无)
     * @param vmRssKb   / 常驻内存 KB (status Vm* 列, 单位恒 kB)
     * @param vmSizeKb  / 虚拟内存 KB
     * @param vmHwmKb   / RSS 峰值 KB
     * @param vmPeakKb  / 虚拟内存峰值 KB
     * @param vmSwapKb  / 换出内存 KB
     * @param nice      调度优先级 (stat field 19)
     * @param utimeTicks 用户态累计 CPU tick (stat field 14)
     * @param stimeTicks 内核态累计 CPU tick (stat field 15)
     */
    public record ProcInfoSnapshot(
            String state,
            Integer threads,
            Integer tracerPid,
            Long vmRssKb,
            Long vmSizeKb,
            Long vmHwmKb,
            Long vmPeakKb,
            Long vmSwapKb,
            Integer nice,
            Long utimeTicks,
            Long stimeTicks
    ) {
    }

    /**
     * 解析 {@link #buildProcInfoCommand} 输出.
     * <p>
     * stat 行: 取最后一个 {@code )} 之后的 token (comm 可含空格/右括号, 内核保证
     * 右括号后是定长字段) — t[0]=state, t[11]=utime, t[12]=stime, t[16]=nice,
     * t[17]=num_threads. status 行: {@code Key:  Value} 按白名单取, 是 state/threads/
     * Vm* 的优先真相源 (无条件覆盖 stat 的兜底值).
     *
     * @param stdout 可为 null/空 (进程已退出 / 全部读不到) → null (采集层判"该块失败")
     */
    public static ProcInfoSnapshot parseProcInfo(String stdout) {
        if (stdout == null || stdout.isBlank()) return null;
        String state = null;
        Integer threads = null;
        Integer tracerPid = null;
        Long vmRssKb = null;
        Long vmSizeKb = null;
        Long vmHwmKb = null;
        Long vmPeakKb = null;
        Long vmSwapKb = null;
        Integer nice = null;
        Long utimeTicks = null;
        Long stimeTicks = null;

        for (String rawLine : stdout.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            if (STAT_LINE.matcher(line).find()) {
                // stat 行: comm 含空格/右括号 → 最后一个 ')' 之后的 token 序列才是定长字段
                int close = line.lastIndexOf(')');
                if (close < 0 || close == line.length() - 1) continue;
                String[] t = line.substring(close + 1).trim().split("\\s+");
                if (t.length < 18) continue;  // 字段不足 (异常形态) → 整行放弃, 不产出半截数据
                if (state == null) state = t[0];
                if (threads == null) threads = parseInteger(t[17]);
                if (nice == null) nice = parseInteger(t[16]);
                if (utimeTicks == null) utimeTicks = parseLong(t[11]);
                if (stimeTicks == null) stimeTicks = parseLong(t[12]);
            } else {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String key = line.substring(0, colon).trim();
                String value = line.substring(colon + 1).trim();
                // status 是优先真相源 — 无条件覆盖 (cat 先 stat 后 status, stat 只兜底):
                // status State 是全文 "S (sleeping)", 比 stat 紧凑 "S" 更可读
                switch (key) {
                    case "State" -> state = value;
                    case "Threads" -> threads = parseInteger(value);
                    case "TracerPid" -> tracerPid = parseInteger(value);
                    case "VmRSS" -> vmRssKb = parseKb(value);
                    case "VmSize" -> vmSizeKb = parseKb(value);
                    case "VmHWM" -> vmHwmKb = parseKb(value);
                    case "VmPeak" -> vmPeakKb = parseKb(value);
                    case "VmSwap" -> vmSwapKb = parseKb(value);
                    default -> { /* 未收录 key 忽略 (内核版本增减不敏感) */ }
                }
            }
        }
        return new ProcInfoSnapshot(state, threads, tracerPid, vmRssKb, vmSizeKb,
                vmHwmKb, vmPeakKb, vmSwapKb, nice, utimeTicks, stimeTicks);
    }

    // ============== 解析: 复合命令 ==============

    /**
     * 复合命令解析结果 (进程画像残余 + 主机画像; 全字段可 null = 对应子命令无输出).
     *
     * @param clkTck  CLK_TCK (进程 CPU 差分分母; null = getconf 缺失 → 不落 rate)
     * @param pageSize 页大小 (字节; 保留给未来把 stat rss 页数换算 KB 用, 当前 RSS 直接取 status Vm* kB)
     */
    public record CompositeSnapshot(
            String exe,
            Boolean exeDeleted,
            Integer fdCount,
            Integer oomScoreAdj,
            Long ioReadBytes,
            Long ioWriteBytes,
            Long fdLimitSoft,
            Long fdLimitHard,
            String cgroup,
            Integer clkTck,
            Long pageSize,
            Integer cores,
            Double load1,
            Double load5,
            Double load15,
            CpuTicks cpuTicks,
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

    /** 首次扫描到的 key= 位置之前的 key 合法性 — K 全大写字母/下划线, 排除值中含 = 的误判 */
    private static final Pattern KEY_LINE = Pattern.compile("^([A-Z_]+)=(.*)$", Pattern.DOTALL);

    /**
     * 解析 {@link #buildCompositeCommand} 输出 — 逐行 {@code K=V}, 按 key 分发.
     * <p>
     * 行正则 {@code ^([A-Z_]+)=(.*)}: key 全大写排除值内含 {@code =} 的误切
     * (EXE 路径可含任意字符, 但行首只会是我们的 K). 单行解析失败只丢该字段.
     *
     * @param stdout     可为 null/空 (进程已退出 / 全部读不到) → null (采集层判"该块失败")
     * @param deployPath DiskBlock.path 回传值 (df 输出的挂载列可能含空格, 不解析它)
     */
    public static CompositeSnapshot parseComposite(String stdout, String deployPath) {
        if (stdout == null || stdout.isBlank()) return null;
        String exe = null;
        Boolean exeDeleted = null;
        Integer fdCount = null;
        Integer oomScoreAdj = null;
        Long ioReadBytes = null;
        Long ioWriteBytes = null;
        Long fdLimitSoft = null;
        Long fdLimitHard = null;
        String cgroup = null;
        Integer clkTck = null;
        Long pageSize = null;
        Integer cores = null;
        Double load1 = null;
        Double load5 = null;
        Double load15 = null;
        CpuTicks cpuTicks = null;
        Long memTotalKb = null;
        Long memFreeKb = null;
        Long memAvailableKb = null;
        Boolean memAvailableApprox = null;
        Long buffersKb = null;
        Long cachedKb = null;
        Long swapTotalKb = null;
        Long swapFreeKb = null;
        Long uptimeSec = null;
        DiskBlock disk = null;
        DiskBlock diskInode = null;

        for (String rawLine : stdout.split("\n")) {
            java.util.regex.Matcher m = KEY_LINE.matcher(rawLine);
            if (!m.matches()) continue;
            String key = m.group(1);
            String value = m.group(2).trim();
            switch (key) {
                case "EXE" -> {
                    if (exe == null) {
                        exe = value.isEmpty() ? null : value;
                        exeDeleted = exe != null && exe.endsWith(" (deleted)");
                    }
                }
                case "FD" -> {
                    if (fdCount == null) {
                        Integer n = parseInteger(value);
                        // 0 = 无权限 (ls 报错被吞, wc 数到 0) — 进程至少有 std 三 fd, 0 必是读不到
                        fdCount = (n != null && n > 0) ? n : null;
                    }
                }
                case "OOM" -> { if (oomScoreAdj == null) oomScoreAdj = parseInteger(value); }
                case "IO" -> {
                    long[] io = parseIo(value);
                    if (ioReadBytes == null) ioReadBytes = io[0] < 0 ? null : io[0];
                    if (ioWriteBytes == null) ioWriteBytes = io[1] < 0 ? null : io[1];
                }
                case "LIMITS" -> {
                    String[] t = value.split("\\s+");
                    // "Max open files <soft> <hard> files" — 末三列 soft/hard/units
                    if (fdLimitSoft == null && t.length >= 3) {
                        fdLimitSoft = parseLong(t[t.length - 3]);
                        fdLimitHard = parseLong(t[t.length - 2]);
                    }
                }
                case "CGROUP" -> {
                    if (cgroup == null) cgroup = value.isEmpty() ? null : value;
                }
                case "CLK" -> { if (clkTck == null) clkTck = parseInteger(value); }
                case "PAGE" -> { if (pageSize == null) pageSize = parseLong(value); }
                case "CORES" -> { if (cores == null) cores = parseInteger(value); }
                case "LOAD" -> {
                    String[] t = value.split("\\s+");
                    if (t.length >= 3) {
                        if (load1 == null) load1 = parseDouble(t[0]);
                        if (load5 == null) load5 = parseDouble(t[1]);
                        if (load15 == null) load15 = parseDouble(t[2]);
                    }
                }
                case "CPUSTAT" -> {
                    if (cpuTicks == null) cpuTicks = parseCpuTicks(value);
                }
                case "MEMINFO" -> {
                    String[] entries = value.split(";");
                    for (String entry : entries) {
                        int colon = entry.indexOf(':');
                        if (colon <= 0) continue;
                        String k = entry.substring(0, colon).trim();
                        String num = entry.substring(colon + 1).trim().split("\\s+")[0];
                        Long v = parseLong(num);
                        switch (k) {
                            case "MemTotal" -> { if (memTotalKb == null) memTotalKb = v; }
                            case "MemFree" -> { if (memFreeKb == null) memFreeKb = v; }
                            case "MemAvailable" -> {
                                if (memAvailableKb == null) {
                                    memAvailableKb = v;
                                    memAvailableApprox = false;
                                }
                            }
                            case "Buffers" -> { if (buffersKb == null) buffersKb = v; }
                            case "Cached" -> { if (cachedKb == null) cachedKb = v; }
                            case "SwapTotal" -> { if (swapTotalKb == null) swapTotalKb = v; }
                            case "SwapFree" -> { if (swapFreeKb == null) swapFreeKb = v; }
                            default -> { /* 未收录 key 忽略 */ }
                        }
                    }
                }
                case "UPTIME" -> {
                    if (uptimeSec == null) {
                        Double up = parseDouble(value.split("\\s+")[0]);
                        uptimeSec = up == null ? null : up.longValue();
                    }
                }
                case "DF" -> {
                    if (disk == null) disk = parseDf(value, deployPath, "KB");
                }
                case "DF_I" -> {
                    if (diskInode == null) diskInode = parseDf(value, deployPath, "inodes");
                }
                default -> { /* 未收录 key 忽略 */ }
            }
        }
        // MemAvailable 近似 (kernel 3.10 无此列): MemFree + Buffers + Cached 老公式
        if (memAvailableKb == null && memFreeKb != null) {
            memAvailableKb = memFreeKb
                    + (buffersKb == null ? 0L : buffersKb)
                    + (cachedKb == null ? 0L : cachedKb);
            memAvailableApprox = true;
        }
        return new CompositeSnapshot(exe, exeDeleted, fdCount, oomScoreAdj, ioReadBytes,
                ioWriteBytes, fdLimitSoft, fdLimitHard, cgroup, clkTck, pageSize, cores,
                load1, load5, load15, cpuTicks, memTotalKb, memFreeKb, memAvailableKb,
                memAvailableApprox, buffersKb, cachedKb, swapTotalKb, swapFreeKb,
                uptimeSec, disk, diskInode);
    }

    /** 解析 IO 压行 ("read_bytes: 123;write_bytes: 456;") → [read, write], 读不到为 -1 */
    private static long[] parseIo(String value) {
        long read = -1;
        long write = -1;
        if (value != null && !value.isBlank()) {
            for (String entry : value.split(";")) {
                int colon = entry.indexOf(':');
                if (colon <= 0) continue;
                String k = entry.substring(0, colon).trim();
                Long v = parseLong(entry.substring(colon + 1).trim());
                if (v == null) continue;
                if ("read_bytes".equals(k) && read < 0) read = v;
                if ("write_bytes".equals(k) && write < 0) write = v;
            }
        }
        return new long[]{read, write};
    }

    /** 解析 /proc/stat 首行 cpu 聚合 → CpuTicks (token 不足按 0 补齐; 非 "cpu " 行 → null) */
    private static CpuTicks parseCpuTicks(String value) {
        if (value == null || !value.startsWith("cpu ")) return null;
        String[] t = value.trim().split("\\s+");
        // t[0]="cpu", 1..8 = user nice system idle iowait irq softirq steal (再往后 4.x 内核额外列忽略)
        long user = parseLong(t.length > 1 ? t[1] : "0");
        long niceV = parseLong(t.length > 2 ? t[2] : "0");
        long system = parseLong(t.length > 3 ? t[3] : "0");
        long idle = parseLong(t.length > 4 ? t[4] : "0");
        long iowait = parseLong(t.length > 5 ? t[5] : "0");
        long irq = parseLong(t.length > 6 ? t[6] : "0");
        long softirq = parseLong(t.length > 7 ? t[7] : "0");
        long steal = parseLong(t.length > 8 ? t[8] : "0");
        return new CpuTicks(user, niceV, system, idle, iowait, irq, softirq, steal);
    }

    /**
     * 解析 df POSIX 单行 → DiskBlock.
     * <p>
     * 形态: {@code Filesystem 1024-blocks Used Available Capacity Mounted-on} —
     * 取 t[1..4] (总量/已用/可用/百分比), path 用入参回传 (挂载列可能含空格不解析).
     *
     * @param unit "KB" / "inodes"
     */
    private static DiskBlock parseDf(String value, String deployPath, String unit) {
        if (value == null || value.isBlank()) return null;
        String[] t = value.trim().split("\\s+");
        if (t.length < 5) return null;
        Long total = parseLong(t[1]);
        Long used = parseLong(t[2]);
        Long avail = parseLong(t[3]);
        Double pct = parseDouble(t[4].replace("%", ""));
        if (total == null && used == null && avail == null) return null;
        return new DiskBlock(deployPath, total, used, avail, pct, unit);
    }

    // ============== 数值解析 (fail-soft) ==============

    /** "16332000 kB" → 16332000 (取首个 token); 非数字 → null */
    private static Long parseKb(String value) {
        if (value == null || value.isBlank()) return null;
        return parseLong(value.split("\\s+")[0]);
    }

    private static Integer parseInteger(String s) {
        try {
            return s == null || s.isBlank() ? null : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseLong(String s) {
        try {
            return s == null || s.isBlank() ? null : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDouble(String s) {
        try {
            return s == null || s.isBlank() ? null : Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
