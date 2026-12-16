package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.process.dto.PortBinding;

import java.time.Instant;
import java.util.List;

/**
 * 进程匹配候选 (1 行 {@code ps} 解析后的内存表示).
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §3.6} — 用于:
 * <ul>
 *     <li>实时测试 ({@code POST /process/{id}/test-patterns}) 返回给 UI</li>
 *     <li>confirm-bind 服务端再匹 ({@code POST /process/{id}/confirm-bind}) 内部使用</li>
 *     <li>start 链路读 /proc/&lt;pid&gt;/{cwd,cmdline,startTime} (v2 探活基础数据)</li>
 * </ul>
 * <p>
 * ppid 为 0 时 ps 输出是 {@code "-"} (dash), 解析为 {@code null}; 其他字段允许为 {@code null}
 * (部分精简镜像 ps 不支持 cwd / start / etime, 输出 {@code "?"} 或空).
 * <p>
 * <strong>展示信息 vs 判定条件</strong> (2026-09-01 确认的既有设计): {@code cwd} (ps 原值) /
 * {@code realCwd} (/proc 权威值) / {@code listeningPorts} (ss 采集) 三个字段都是<strong>展示信息</strong> —
 * 均<strong>不参与特征匹配</strong> (匹配仅针对 cmdline), 也不参与探活身份比对 / 自动重绑判定
 * (判定只依赖 start_time/user 与候选唯一性).
 *
 * @author Yanglf
 */
public record ProcessCandidate(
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

    /**
     * 旧参数列表紧凑构造器 (listeningPorts 留 null) — 兼容存量调用点 (测试 mock 等),
     * 不要求每个调用方都显式传端口.
     */
    public ProcessCandidate(Integer pid, Integer ppid, String user, String cwd,
                            String realCwd, String startTime, String etime, String cmdline) {
        this(pid, ppid, user, cwd, realCwd, startTime, etime, cmdline, null);
    }

    /**
     * 进程身份元数据 (v1 简化: start 候选=1 时填充, v2 探活消费).
     * <p>
     * 来源: {@code /proc/<pid>/cwd} (readlink), {@code /proc/<pid>/cmdline} (cat + tr \0 ' '),
     * {@code /proc/<pid>} (stat -c %Y, epoch 秒 → Instant), {@code ss -ltnp} (监听端口 + IP).
     * <p>
     * 任一字段读取失败 (权限不足 / /proc 不存在 / 命令超时) → 字段留 null, 不抛异常.
     * <p>
     * {@code listeningPorts} 三态语义: {@code null} = 未采集 / 查询失败 (ss 缺失、命令异常 —
     * 此时前端显示"未知", 不冒充"无监听"); 空列表 = 进程存活但确实没有可见监听端口;
     * 非空 = {@link PortBinding} 列表 (按 ip+port 排序去重, 双栈保留两条).
     *
     * @param user           ps -o user= -p &lt;pid&gt; (v1 简化: 与候选里 user 一致)
     * @param cwd            readlink /proc/&lt;pid&gt;/cwd
     * @param startTime      stat -c %Y /proc/&lt;pid&gt; (epoch 秒) → UTC Instant
     * @param pinnedCmdline  cat /proc/&lt;pid&gt;/cmdline | tr '\0' ' '
     * @param listeningPorts ss -ltnp 采集的 TCP 监听绑定 (按 ip+port 排序去重; null=未知, 空=无监听)
     */
    public record Meta(
            String user,
            String cwd,
            Instant startTime,
            String pinnedCmdline,
            List<PortBinding> listeningPorts
    ) {
        /** 旧参数列表紧凑构造器 (listeningPorts 留 null) — 兼容存量调用点. */
        public Meta(String user, String cwd, Instant startTime, String pinnedCmdline) {
            this(user, cwd, startTime, pinnedCmdline, null);
        }
    }
}