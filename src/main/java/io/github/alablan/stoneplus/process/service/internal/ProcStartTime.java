package io.github.alablan.stoneplus.process.service.internal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 进程启动时间 (epoch 秒) 计算 — 替代 {@code stat -c %Y /proc/<pid>}.
 * <p>
 * 背景: procfs 目录的 mtime (stat %Y) 在部分系统 / 容器环境下不等于进程真实启动时间
 * (实测目标主机恒晚 ~1h16m, 与 ps lstart/etime 自洽值矛盾), 导致身份字段错误 +
 * 探活漂移检测误判. {@code ps -o lstart} 虽可靠但是远端本地时区显示串, 解析需知道远端时区.
 * <p>
 * 算法: 同一连接内取 {@code date +%s} (远端当前 epoch) 与 {@code ps -o etimes=}
 * (进程已运行秒数), {@code startEpoch = now - etimes} — 免时区、免 procfs mtime 行为依赖,
 * 与 ps lstart/etime 语义自洽.
 *
 * @author Yanglf
 */
public final class ProcStartTime {

    /**
     * 启动时间比对容差 (秒): {@code now - etimes} 受 etimes 整数秒取整影响有 ±1s 抖动,
     * 身份比对/全量刷新时容差 2s (进程真实重启间隔远大于此, 不影响漂移检测).
     */
    public static final long START_TIME_TOLERANCE_SECONDS = 2;

    private static final Pattern NOW_ETIMES = Pattern.compile("NOW=(\\d+)\\s+ETIMES=(\\d*)");

    private ProcStartTime() {}

    /**
     * 单条命令: 远端当前 epoch + 进程已运行秒数.
     * <p>
     * {@code ps -o etimes=} 输出可能带前导空格对齐, 用 {@code tr -d ' '} 清掉 (shell 命令替换
     * 只去尾部换行, 不去前导空格); 进程不存在时 ps 输出空 → {@code ETIMES=} 为空.
     */
    public static String buildCommand(int pid) {
        return "echo \"NOW=$(date +%s) ETIMES=$(ps -o etimes= -p " + pid
                + " 2>/dev/null | tr -d ' ')\"";
    }

    /**
     * 解析命令输出 → 启动 epoch 秒 (null = 无法计算: 进程不存在 / 输出异常).
     * <p>
     * 输出形如 {@code NOW=1787894917 ETIMES=20578}.
     */
    public static Long parseStartEpoch(String stdout) {
        if (stdout == null) return null;
        Matcher m = NOW_ETIMES.matcher(stdout);
        if (!m.find()) return null;
        String etimes = m.group(2);
        if (etimes == null || etimes.isEmpty()) return null;
        try {
            return Long.parseLong(m.group(1)) - Long.parseLong(etimes);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
