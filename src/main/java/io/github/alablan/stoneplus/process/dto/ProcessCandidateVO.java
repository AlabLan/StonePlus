package io.github.alablan.stoneplus.process.dto;

import java.util.List;

/**
 * 进程匹配候选 VO (实时测试响应 + confirm-bind 内部使用).
 * <p>
 * 字段语义详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §3.6}:
 * <ul>
 *     <li>{@code pid} - 进程 PID</li>
 *     <li>{@code ppid} - 父进程 PID (null 表示父进程已死, 或 ps 输出 {@code -})</li>
 *     <li>{@code user} - 进程用户</li>
 *     <li>{@code cwd} - ps 输出的工作目录原始值 (部分系统如 CentOS procps 显示 {@code -}, 不可靠)</li>
 *     <li>{@code realCwd} - /proc/&lt;pid&gt;/cwd 权威值 (特征测试批量读取, null = 读取失败/权限不足)</li>
 *     <li>{@code startTime} - ps {@code -o start} 原始字符串 (GNU ps: {@code HH:MM} / {@code MMM DD})</li>
 *     <li>{@code etime} - ps {@code -o etime} 原始字符串 (e.g. {@code [[DD-]hh:]mm:ss})</li>
 *     <li>{@code cmdline} - 完整命令行 (空格合并)</li>
 *     <li>{@code listeningPorts} - TCP 监听绑定 (ss -ltnp 采集, 按 ip+port 排序去重;
 *     null=未知, 空=无监听) — <strong>仅展示, 不参与特征匹配</strong> (与 realCwd 同模式).
 *     每项含 {@link PortBinding#ip()} + {@link PortBinding#port()}, 双栈保留两条</li>
 * </ul>
 *
 * @author Yanglf
 */
public record ProcessCandidateVO(
        Integer pid,
        Integer ppid,
        String user,
        String cwd,
        String realCwd,
        String startTime,
        String etime,
        String cmdline,
        List<PortBinding> listeningPorts
) {
    /** 旧参数列表紧凑构造器 (listeningPorts 留 null) — 兼容存量调用点. */
    public ProcessCandidateVO(Integer pid, Integer ppid, String user, String cwd,
                              String realCwd, String startTime, String etime, String cmdline) {
        this(pid, ppid, user, cwd, realCwd, startTime, etime, cmdline, null);
    }
}