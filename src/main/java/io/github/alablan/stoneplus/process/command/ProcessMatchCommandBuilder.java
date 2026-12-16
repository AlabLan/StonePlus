package io.github.alablan.stoneplus.process.command;

import io.github.alablan.stoneplus.process.dto.PortBinding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 进程纳管 SSH 命令构造器.
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §3.2} — 链式 grep + DONE marker.
 * 全部命令字面量集中在本类, 便于单测覆盖和复用.
 *
 * <h2>{@code grep '[X]'} 隔位包 (v3, 2026-11-13: 防自匹配 + 防字面泄漏)</h2>
 * 特征首字母放进字符类 {@code []}: {@code node} → {@code [n]ode}.
 * <ul>
 *     <li>目标进程: {@code node output/server/index.mjs} 含 {@code node} → 正则 {@code [n]ode} 命中</li>
 *     <li>grep 自身: cmdline 是 {@code grep [n]ode}, 字符串里没有连续 {@code node} → 不命中</li>
 * </ul>
 * <p>
 * <strong>v3 起改为隔位包 — 相邻两个原始字符之间必插 ≥1 个字符</strong>
 * ({@code node} → {@code [n]o[d]e}). 双目标:
 * <ol>
 *     <li><b>防自匹配</b> (原有): grep 进程自己的 cmdline 不含特征全文 → ps 输出里 grep
 *         那一行不会命中自己 → 候选数不被平台自己的进程污染</li>
 *     <li><b>防跨进程字面泄漏</b> (新增): cmdline 里也不再出现特征的任意长度 ≥2 的
 *         连续片段 → 远端脚本的模糊占用检查 (如 {@code ps -ef | grep [D]inky}) 不会把
 *         平台探测进程当成"服务在运行" → 远端拒绝启动 (生产环境 Dinky 实例
 *         "停止成功/启动失败" 实证). 详见 {@link #escapeForGrep} javadoc</li>
 * </ol>
 * <p>
 * <strong>必须使用正则模式, 不能用 {@code grep -F}</strong>: {@code -F} 固定字符串模式下
 * {@code [n]ode} 是字面量 (方括号是普通字符), 与任何进程 cmdline 都不匹配 — 这是
 * v1 早期发现的致命缺陷 (真实机器上所有特征都匹配不到, 详见 SPEC §3.2 勘误).
 *
 * <h2>正则元字符转义</h2>
 * 特征中若含 ERE 元字符 ({@code \ ^ $ . [ ] | ( ) * + ? { }}), 前置 {@code \} 转义,
 * 保持"子串字面匹配"语义, 避免 {@code myapp.jar} 里的 {@code .} 意外匹配任意字符.
 *
 * <h2>单引号特征</h2>
 * 特征含单引号时用 bash 技巧 {@code '\''} 转义, 保证命令字符串完整.
 *
 * <h2>DONE marker</h2>
 * 候选=0 时整条 {@code ps | grep | grep | ...} 管道退出码非零, marker 保证 SSH exit 始终为 0,
 * 框架按 marker 判定"命令执行成功" (无需 read exit code, 见 SPEC §3.2).
 *
 * @author Yanglf
 */
public final class ProcessMatchCommandBuilder {

    /**
     * 匹配命令的尾部 marker — 候选=0 时整条管道失败, marker 让 exit code 始终为 0.
     */
    public static final String DONE_MARKER = "---STONE_PLUS_DONE---";

    /** ERE (扩展正则) 元字符 — 特征中出现的这些字符在正则里前置反斜杠转义 */
    private static final String GREP_META_CHARS = "\\^$.[]|()*+?{}";

    private ProcessMatchCommandBuilder() {
        // 静态工具类
    }

    /**
     * 构造 ps+grep 链式过滤命令 (末尾含 DONE marker, 保证 exit 恒 0).
     * <p>
     * 输出格式 (GNU ps 默认 tab 分隔字段):
     * <pre>
     *   PID PPID USER CWD START ETIME CMD
     *   12345  0 root /opt/myapp 10:23 01:23 java -jar myapp.jar
     * </pre>
     *
     * @param patterns 特征数组 (按顺序链式 grep, AND 关系)
     * @return 多行命令 (一行 ps, 多行 grep, 末尾 echo marker)
     */
    public static String buildMatchCommand(List<String> patterns) {
        return buildMatchCommand(patterns, List.of());
    }

    /**
     * 构造 ps + 包含 grep + 排除 grep -v 链式过滤命令 (v2, 2026-09-22; 末尾含 DONE marker).
     * <p>
     * 语义: 每个包含特征必须命中 (AND), 每个排除特征必须不命中 — 镜像关系.
     * 管道顺序: 包含链在前、排除链在后 (先收窄再剔除, 语义等价但排除链处理行数更少).
     * <p>
     * <strong>防自匹配技巧对 {@code -v} 同样成立</strong>: {@code grep -v [x]ode} 进程自身
     * cmdline 含 {@code [x]ode} 不含 {@code node}, 不会被自己排除, 也不会被包含链误伤 —
     * {@link #escapeForGrep} 原样复用.
     *
     * @param includes 包含特征数组 (必填非空, 按顺序链式 grep, AND 关系)
     * @param excludes 排除特征数组 (可空, 按顺序链式 grep -v)
     * @return 多行命令 (一行 ps, 多行 grep, 末尾 echo marker)
     */
    public static String buildMatchCommand(List<String> includes, List<String> excludes) {
        if (includes == null || includes.isEmpty()) {
            throw new IllegalArgumentException("包含特征不能为空");
        }
        List<String> safeExcludes = excludes == null ? List.of() : excludes;
        StringBuilder sb = new StringBuilder();
        // 用 lstart (完整启动时间, 如 "Thu Mar 27 16:11:56 2025") 而非 start (跨年份只显示 "Mar 27" 无年份, 歧义)
        sb.append("ps -eww -o pid,ppid,user,cwd,lstart,etime,cmd --no-headers");
        for (String pattern : includes) {
            appendGrep(sb, pattern, false);
        }
        for (String pattern : safeExcludes) {
            appendGrep(sb, pattern, true);
        }
        // 必须单行: bash -c 收到多行命令时, 换行后以 ';' 开头的续行会被判为
        // "syntax error near unexpected token ';'" (真实机器全量复现, SPEC §3.2 勘误 2)
        sb.append(" ; echo \"").append(DONE_MARKER).append("\"");
        return sb.toString();
    }

    /** 追加一段 grep: 正则模式 + 防自匹配 + 单引号包裹 ({@code exclude=true} 时为 {@code grep -v}). */
    private static void appendGrep(StringBuilder sb, String pattern, boolean exclude) {
        // 正则模式 + 防自匹配; 特征元字符已转义 (见 escapeForGrep)
        String safe = escapeForGrep(pattern);
        // 单引号包裹; 特征内的 ' 用 bash '\'' 技巧转义
        String quoted = safe.replace("'", "'\\''");
        sb.append(" | grep ").append(exclude ? "-v " : "").append('\'').append(quoted).append('\'');
    }

    /**
     * 特征 → grep 正则模式 (v3, 2026-11-13: 防自匹配 + 防字面泄漏).
     * <p>
     * <h2>双目标</h2>
     * <ol>
     *     <li><b>防自匹配</b> — grep 进程自己的 cmdline 不得含特征全文. ps 输出里 grep
     *         那一行若命中自己 → 候选恒 ≥1 → confirm-bind 会绑到平台自己的进程,
     *         启动预匹配会误判"进程已在运行"</li>
     *     <li><b>防跨进程字面泄漏</b> — cmdline 里也不得含特征的任意长度 ≥2 的连续片段.
     *         远端脚本的占用检查是全局模糊匹配 ({@code ps -ef | grep [D]inky}), 会把平台
     *         探测进程当成"服务在运行" → 远端拒绝启动 (生产环境 Dinky 实例
     *         "停止成功/启动失败" 实证: 平台探测进程 PID 更小, 被脚本的 updatePid 选中)</li>
     * </ol>
     * <p>
     * <h2>规则 — 隔位包 (纯 ASCII 特征)</h2>
     * 相邻两个原始字符之间必插 ≥1 个字符:
     * <ul>
     *     <li>ERE 元字符 → {@code \} + 字符 (反斜杠与左侧隔开) → 其后继必须被隔离</li>
     *     <li>非元字符, 前一位已隔离 → 原样输出 (省长度)</li>
     *     <li>非元字符, 前一位未隔离 → {@code [c]} (与左右邻居都不相邻)</li>
     * </ul>
     * 首字符自动被隔离 → 防自匹配能力自动保留, 且不再依赖"首字符进字符类"这一个小把戏
     * (v1 对首字符是元字符的特征直接放弃防自匹配: {@code $JAVA_HOME} → {@code \$JAVA_HOME},
     * cmdline 里 "JAVA_HOME" 仍连续 → grep 命中自己; v3 修掉).
     * <p>
     * 例:
     * <ul>
     *     <li>{@code "node"} → {@code [n]o[d]e}</li>
     *     <li>{@code "-jar"} → {@code [-]j[a]r} ({@code -} 不是 ERE 元字符)</li>
     *     <li>{@code "myapp.jar"} → {@code [m]y[a]p[p]\.[j]a[r]} ({@code .} 转义)</li>
     *     <li>{@code "/opt/myapp"} → {@code [/]o[p]t[/]m[y]a[p]p}</li>
     *     <li>{@code "$JAVA_HOME"} → {@code \$[J]A[V]A[_]H[O]M[E]}</li>
     * </ul>
     * <p>
     * <h2>非 ASCII 特征走 legacy 形态</h2>
     * 两害相权取其轻:
     * <ul>
     *     <li>POSIX 字符类在多字节 locale 下语义不可靠 — {@code [中]} 会退化成"三个字节的
     *         集合" (C locale 实测: 19600 条中文两字行里 333 行被误命中, 如"在世"/"用世")</li>
     *     <li>而"原样输出"会让特征全文进 cmdline → 丢防自匹配 → 候选恒 ≥1 (更严重:
     *         平台自己的功能失效, 不只是误伤远端脚本)</li>
     * </ul>
     * 非 ASCII 特征保持 v1 形态 (首字符进字符类) = 零回归; 生产样本近乎为零.
     * <p>
     * <h2>已知例外</h2>
     * 每个被包字符都会贡献一个 {@code [c]} 形态片段 — 当该形态<strong>恰好也是原特征的连续片段</strong>
     * 时（特征本身含方括号时可能发生）就会拼回: {@code x[1]} → cmdline {@code [x]\[[1]\]} 含 {@code [1]}
     * （{@code [1]} 里的 {@code [} 与 {@code ]} 是插入的, {@code 1} 是原始字符）→ 业务关键词不会带方括号, 可接受.
     * <p>
     * 注: 原始特征里的 {@code [} / {@code ]} 是 ERE 元字符 → 走转义分支 ({@code prevIsolated=false})
     * → 其<strong>后继</strong>字符必被包成 {@code [c]} → 这才是拼回片段的真正来源.
     * <p>
     * <h2>威胁模型</h2>
     * 只挡<strong>字面子串匹配</strong> (远端 {@code grep} / {@code pgrep -f} 传普通关键词);
     * 正则型占用检查 (如 {@code pgrep -f 'D.*y'}) 仍可能命中 — 根治须脚本侧精确匹配.
     */
    static String escapeForGrep(String pattern) {
        if (pattern == null || pattern.isEmpty()) return pattern;
        // 非 ASCII 特征: 保持 v1 形态 (见 javadoc「非 ASCII 特征走 legacy 形态」)
        if (!isAscii(pattern)) return legacyEscapeForGrep(pattern);
        StringBuilder sb = new StringBuilder(pattern.length() * 2 + 8);
        boolean prevIsolated = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (GREP_META_CHARS.indexOf(c) >= 0) {
                // 元字符: 前置 \ 转义 (与左侧隔开) → 其后继必须被隔离
                sb.append('\\').append(c);
                prevIsolated = false;
            } else if (prevIsolated) {
                // 前一位已被方括号隔开 → 本位可裸奔 (省长度)
                sb.append(c);
                prevIsolated = false;
            } else {
                // 强制隔离: [c] 与左右邻居都不相邻
                sb.append('[').append(c).append(']');
                prevIsolated = true;
            }
        }
        return sb.toString();
    }

    /**
     * v1 形态 — 首字符进字符类防自匹配 (仅非 ASCII 特征走这条, 见 {@link #escapeForGrep}).
     */
    private static String legacyEscapeForGrep(String pattern) {
        StringBuilder sb = new StringBuilder(pattern.length() + 8);
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (GREP_META_CHARS.indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        String quoted = sb.toString();
        char first = quoted.charAt(0);
        // 首字符是 [ 或已转义 (\) 时不能包字符类 ([[ 或 \[ 会破坏语法), 放弃防自匹配 —
        // 此时 grep 进程 cmdline 含反斜杠, 与目标特征字符串不同, 自匹配风险已很低
        if (first == '[' || first == '\\') {
            return quoted;
        }
        return "[" + first + "]" + quoted.substring(1);
    }

    /**
     * 特征是否全为 ASCII — 非 ASCII 走 legacy 形态 (见 {@link #escapeForGrep} javadoc).
     */
    private static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) return false;
        }
        return true;
    }

    /**
     * 构造批量读取候选 PID 真实工作目录的命令.
     * <p>
     * ps 的 {@code cwd} 列在部分机器 (如 CentOS procps) 显示 {@code -}, 不可靠;
     * 这里对每个候选 PID 读 {@code /proc/<pid>/cwd} 权威值.
     * <ul>
     *     <li>优先 {@code readlink /proc/<pid>/cwd} (GNU coreutils, CentOS/Ubuntu 标配)</li>
     *     <li>无 readlink 的极简镜像 fallback 到 {@code ls -ld} + {@code sed} 提取 {@code -> } 后路径
     *     (POSIX ls + sed, 必然存在)</li>
     *     <li>读取失败 (权限不足 / 进程已退出) → cwd 置 {@code -}, 与 ps 原值语义一致</li>
     * </ul>
     * <p>
     * 输出 tab 分隔 {@code PID\tCWD} 每行一行 — tab 分隔避免 CWD 含空格时解析错位.
     *
     * @param pids 候选 PID 列表
     * @return 单行 bash 命令
     */
    public static String buildReadCwdCommand(List<Integer> pids) {
        if (pids == null || pids.isEmpty()) {
            throw new IllegalArgumentException("pids 不能为空");
        }
        StringBuilder sb = new StringBuilder(96 + pids.size() * 8);
        sb.append("for p in ");
        for (Integer pid : pids) {
            sb.append(pid).append(' ');
        }
        sb.append("; do c=$(readlink /proc/$p/cwd 2>/dev/null");
        sb.append(" || ls -ld /proc/$p/cwd 2>/dev/null | sed -n 's/.*-> //p'); ");
        sb.append("[ -z \"$c\" ] && c=-; ");
        sb.append("printf '%s\\t%s\\n' \"$p\" \"$c\"; done");
        return sb.toString();
    }

    // ============== 监听端口采集 (2026-09-01) ==============

    /**
     * 监听端口采集命令 (首选) — 单条 {@code ss} 全量输出, 一次 exec 拿全部 pid 的监听端口.
     * <p>
     * 设计决策:
     * <ul>
     *     <li><strong>单条命令无 pid 插值</strong> — 固定字符串, 零注入面, 且 CannedCommands
     *     精确匹配可直接 stub (对比 {@link #buildReadCwdCommand} 的 for 循环逐 pid 一条命令,
     *     这里一次 exec 更优)</li>
     *     <li>{@code ss -ltnp}: iproute2 (现代主流发行版 CentOS 7+ / Ubuntu / Debian 默认安装);
     *     {@code -l} LISTEN / {@code -t} TCP / {@code -n} 数字端口 / {@code -p} 带进程 PID</li>
     *     <li>{@code PATH=$PATH:/usr/sbin:/sbin} 前缀: Jsch exec 通道<strong>无 tty 非登录
     *     shell</strong>, PATH 常不含 {@code /usr/sbin} (CentOS 7 实测仅
     *     {@code /usr/local/bin:/usr/bin:/usr/local/go/bin}), 而 {@code ss} 在
     *     {@code /usr/sbin/ss} → 裸命令 {@code command not found} (2026-09-01 腾讯云真机复现:
     *     exit=127 stdout 空, 误判 ss 不可用而走 netstat fallback). 前缀为固定字符串, 无注入面</li>
     *     <li>{@code 2>/dev/null} 吞 stderr (无权限告警等), 命令失败时 stdout 为空,
     *     调用方据此判定"未知"而非"无监听"</li>
     *     <li><strong>已知边界</strong>: {@code -p} 显示进程 PID 跨 uid 需要 root/sudo —
     *     非特权账号看不到其他用户进程的监听, 该 pid 不会出现在解析结果里 (表现为"无监听").
     *     极端精简镜像无 {@code ss} 时命令失败 → 走 {@link #buildReadListeningPortsFallbackCommand}
     *     fallback, 仍失败才端口留 null (前端显示"未知"), 不冒充"无监听".</li>
     * </ul>
     */
    public static String buildReadListeningPortsCommand() {
        return "PATH=$PATH:/usr/sbin:/sbin ss -ltnp 2>/dev/null";
    }

    /**
     * 监听端口采集 fallback 命令 — {@code netstat} 链 (ss 不可用时降级).
     * <p>
     * 触发条件: {@link #buildReadListeningPortsCommand} 执行后 stdout 为空 (命令缺失 / 无权限 /
     * 命令异常); 调用方按此判定后跑 fallback, 任一成功即用对应解析器.
     * <p>
     * 兼容性:
     * <ul>
     *     <li>{@code netstat -ltnp}: net-tools (古老包, 大量精简镜像 / 嵌入式 / Alpine 仍存在);
     *     {@code -l} LISTEN / {@code -t} TCP / {@code -n} 数字端口 / {@code -p} 带 PID;
     *     {@code PATH=$PATH:/usr/bin:/bin} 前缀与 ss 同因 (Jsch 无 tty PATH 缺目录)</li>
     *     <li>输出与 {@code ss} 差异: 头两行 {@code Active Internet connections...} 装饰行 +
     *     表头, 数据行格式相同 ({@code 0.0.0.0:22} / {@code [::]:8080} /
     *     {@code :::3306}); 末列 {@code PID/Program name} 形如 {@code 1234/sshd} 或
     *     {@code -} (无权限)</li>
     *     <li>如两者都无, 端口留 null (前端显示"未知")</li>
     * </ul>
     * <p>
     * 注: 还有"终极"兜底 — {@code /proc/net/tcp} / {@code /proc/net/tcp6} (任何 Linux 必然存在,
     * 端口十六进制), 但需单独解析器且不含 PID, 价值有限 (无 PID 没法过滤候选), 暂不纳入.
     */
    public static String buildReadListeningPortsFallbackCommand() {
        return "PATH=$PATH:/usr/bin:/bin netstat -ltnp 2>/dev/null";
    }

    /** ss 输出中的 PID 模式: {@code users:(("sshd",pid=1234,fd=3))} → 1234 */
    private static final Pattern SS_PID_PATTERN = Pattern.compile("pid=(\\d+)");

    /**
     * 解析 {@code ss -ltnp} stdout → {@code pid → 监听端口列表} 映射.
     * <p>
     * ss 输出示例 (空格对齐):
     * <pre>
     * State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
     * LISTEN   0      128     0.0.0.0:22          0.0.0.0:*          users:(("sshd",pid=1234,fd=3))
     * LISTEN   0      128     [::]:8080           [::]:*             users:(("java",pid=5678,fd=37))
     * </pre>
     * 解析策略:
     * <ul>
     *     <li>跳过表头行 (State 开头) / 空行 / 无 {@code pid=} 的行 (其他用户进程, 非候选)</li>
     *     <li>Local Address:Port 是第 4 个空白分隔 token ({@code 0.0.0.0:22} / {@code [::]:8080})</li>
     *     <li>端口 = 最后一个 {@code :} 后的数字 (IPv4 / IPv6 双栈同取, {@code $} 锚定)</li>
     *     <li>端口去重 + 升序 (TreeSet), 双栈同端口 (IPv4+IPv6) 自然合并</li>
     * </ul>
     * 同一 pid 多个监听 socket → 合并为一个列表.
     *
     * @param stdout {@code ss -ltnp} 原始输出 (可为 null/空 → 返回空 map)
     * @return pid → 端口列表 (升序去重); 命令输出为空时返回空 map (调用方判定"未知"靠 stdout 空)
     */
    public static Map<Integer, List<PortBinding>> parseListeningPorts(String stdout) {
        Map<Integer, List<PortBinding>> result = new HashMap<>();
        if (stdout == null || stdout.isBlank()) return result;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("State")) continue;
            Matcher pidMatcher = SS_PID_PATTERN.matcher(trimmed);
            if (!pidMatcher.find()) continue;  // 无 pid (其他用户进程 / 非监听行)
            int pid;
            try {
                pid = Integer.parseInt(pidMatcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            PortBinding binding = extractBindingFromLocalAddress(trimmed);
            if (binding == null) continue;
            result.computeIfAbsent(pid, k -> new ArrayList<>()).add(binding);
        }
        // 去重 + 升序 (TreeSet 按 PortBinding.compareTo: ip 升序 + 端口升序),
        // 保证输出稳定可测, 双栈保留两条
        result.replaceAll((k, v) -> List.copyOf(new TreeSet<>(v)));
        return result;
    }

    /**
     * 解析 {@code netstat -ltnp} stdout → {@code pid → 监听端口列表} 映射 (fallback parser).
     * <p>
     * 输出示例 (空格对齐):
     * <pre>
     * Active Internet connections (only servers)
     * Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name
     * tcp        0      0 0.0.0.0:22              0.0.0.0:*               LISTEN      1234/sshd
     * tcp6       0      0 :::8080                 :::*                    LISTEN      5678/java
     * tcp        0      0 192.168.1.1:3306         0.0.0.0:*               LISTEN      -
     * </pre>
     * 与 {@link #parseListeningPorts} 解析策略差异:
     * <ul>
     *     <li>跳过装饰行 {@code Active Internet connections...} / 表头 {@code Proto Recv-Q ...} /
     *     空行 (ss 只需跳表头 {@code State})</li>
     *     <li>PID 在末列 {@code 1234/sshd}, 取 {@code /} 前纯数字部分 (ss 是 {@code pid=1234} 正则)</li>
     *     <li>无权限时末列为 {@code -} → 整行无 pid 跳过 (与 ss 行为一致: 该 pid 不在映射里)</li>
     *     <li>端口提取复用 {@link #extractPortFromLocalAddress} (ss/netstat 数据行第 4 列都是 local addr)</li>
     * </ul>
     *
     * @param stdout {@code netstat -ltnp} 原始输出 (可为 null/空 → 返回空 map)
     * @return pid → 端口列表 (升序去重); 命令输出为空时返回空 map
     */
    public static Map<Integer, List<PortBinding>> parseListeningPortsFromNetstat(String stdout) {
        Map<Integer, List<PortBinding>> result = new HashMap<>();
        if (stdout == null || stdout.isBlank()) return result;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || trimmed.startsWith("Active")
                    || trimmed.startsWith("Proto")) continue;
            // 数据行至少 7 列: Proto Recv-Q Send-Q LocalAddr ForeignAddr State PID/Program
            String[] tokens = trimmed.split("\\s+");
            if (tokens.length < 7) continue;
            // 末列 "1234/sshd" / "-", split '/' 取前半纯数字
            String pidToken = tokens[tokens.length - 1].split("/", 2)[0];
            if (!pidToken.matches("\\d+")) continue;  // '-' / 空 / 非数字 → 跳过
            int pid = Integer.parseInt(pidToken);
            PortBinding binding = extractBindingFromLocalAddress(trimmed);
            if (binding == null) continue;
            result.computeIfAbsent(pid, k -> new ArrayList<>()).add(binding);
        }
        result.replaceAll((k, v) -> List.copyOf(new TreeSet<>(v)));
        return result;
    }

    /**
     * 数据行第 4 列 (Local Address:Port) 拆出 IP + 端口 — ss / netstat 解析共用.
     * <p>
     * 例:
     * <ul>
     *     <li>{@code 0.0.0.0:22} → {@code PortBinding("0.0.0.0", 22)}</li>
     *     <li>{@code 127.0.0.1:8080} → {@code PortBinding("127.0.0.1", 8080)}</li>
     *     <li>{@code [::]:8080} → {@code PortBinding("::", 8080)} (IPv6 去方括号)</li>
     *     <li>{@code [::1]:22} → {@code PortBinding("::1", 22)}</li>
     *     <li>{@code :::3306} → {@code PortBinding("::", 3306)} (netstat tcp6 形式, 无方括号)</li>
     * </ul>
     *
     * @param trimmed 整行 (已 trim)
     * @return 端口绑定, 无法解析返回 null (端口非数字 / 行不足 4 列)
     */
    private static PortBinding extractBindingFromLocalAddress(String trimmed) {
        // 不依赖固定列序 (tokens[3]): ss 新老版本列不同 (新版可能多 Netid 列) —
        // 扫描全行找第一个"形如 ip:port 的 token" (含通配 *:80 / IPv6 [::]:8080 / :::3306),
        // 新老版本 / 有无 Netid 列都能命中. 找不到 → null (整行丢弃, 不产出错误数据).
        String[] tokens = trimmed.split("\\s+");
        for (String token : tokens) {
            PortBinding binding = extractBindingFromToken(token);
            if (binding != null) return binding;
        }
        return null;
    }

    /**
     * 单个 token 拆出 IP + 端口 (ss / netstat 共用, 2026-09-01 改为逐 token 扫描).
     * <p>
     * 例:
     * <ul>
     *     <li>{@code 0.0.0.0:22} → {@code PortBinding("0.0.0.0", 22)}</li>
     *     <li>{@code 127.0.0.1:8080} → {@code PortBinding("127.0.0.1", 8080)}</li>
     *     <li>{@code [::]:8080} → {@code PortBinding("::", 8080)} (IPv6 去方括号)</li>
     *     <li>{@code [::1]:22} → {@code PortBinding("::1", 22)}</li>
     *     <li>{@code :::3306} → {@code PortBinding("::", 3306)} (netstat tcp6 形式, 无方括号)</li>
     *     <li>{@code *:80} → {@code PortBinding("*", 80)} (老 ss 通配)</li>
     *     <li>{@code 0.0.0.0:*} → null (peer 通配, 端口非数字)</li>
     * </ul>
     *
     * @param token 空白分隔后的单个 token (可为任意非地址列, 返回 null 跳过)
     * @return 端口绑定, 无法解析返回 null (端口非数字 / 无冒号)
     */
    private static PortBinding extractBindingFromToken(String token) {
        int colon = token.lastIndexOf(':');
        if (colon < 0 || colon == token.length() - 1) return null;
        // IP 部分 = 冒号前; 端口部分 = 冒号后数字
        String ipPart = token.substring(0, colon);
        String portStr = token.substring(colon + 1);
        // IPv6 方括号处理: "[::]:8080" → ipPart="[::]", portStr="8080"
        //                    ":::3306"   → ipPart="::",   portStr="3306" (netstat 老格式)
        if (ipPart.startsWith("[") && ipPart.endsWith("]")) {
            ipPart = ipPart.substring(1, ipPart.length() - 1);
        } else if (ipPart.endsWith("]")) {
            // 畸形: IPv6 缺左括号 (e.g. "fe80::1]:443") → 剥掉 ipPart 尾部的 ']'.
            // portStr 保持原样 — 若其真有异常残留 (e.g. "8080]"), 下方 \d+ 校验会拒绝整行,
            // 绝不产出错误端口 (2026-09-01 修复: 旧实现误剥 portStr 尾字符, 443 → 44)
            ipPart = ipPart.substring(0, ipPart.length() - 1);
        }
        if (!portStr.matches("\\d+")) return null;
        return new PortBinding(ipPart, Integer.parseInt(portStr));
    }
}
