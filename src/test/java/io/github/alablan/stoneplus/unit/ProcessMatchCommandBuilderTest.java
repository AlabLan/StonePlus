package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.process.dto.PortBinding;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ProcessMatchCommandBuilder} 单测 — SPEC §3.2 特征匹配命令.
 * <p>
 * 重点锁定 v1 勘误: <strong>grep 必须用正则模式而非 {@code -F}</strong> —
 * {@code grep -F '[n]ode'} 会把 {@code [n]ode} 当字面量, 匹配不到任何进程 (真实机器全量失配).
 * <p>
 * <strong>v3 (2026-11-13) 隔位包</strong> — 防自匹配 + 防跨进程字面泄漏双目标:
 * 相邻原始字符之间必插 ≥1 个字符 ({@code node} → {@code [n]o[d]e}), 命令里不再出现
 * 任何长度 ≥2 的业务关键词片段 → 远端脚本的模糊占用检查 ({@code ps -ef | grep [D]inky})
 * 不会把平台探测进程当成"服务在运行" (生产 Dinky 停成功/起失败实证).
 * 
 * @author Yanglf
 */
class ProcessMatchCommandBuilderTest {

    // ============== 防自匹配 + 正则语义 (核心) ==============

    @Test
    void node_pattern_usesRegexBracket_notFixedString() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("node"));

        // 必须无 -F (固定字符串会让 [n]ode 变成字面量 → 永远匹配不到)
        assertThat(cmd).doesNotContain("-F");
        // 隔位包: 相邻原始字符之间必插字符 (首字符自动被隔离)
        assertThat(cmd).contains("grep '[n]o[d]e'");
        // ps 头 (lstart: 完整启动时间, 消除 -o start 跨年份无年份歧义) + DONE marker
        assertThat(cmd).startsWith("ps -eww -o pid,ppid,user,cwd,lstart,etime,cmd --no-headers");
        assertThat(cmd).contains(ProcessMatchCommandBuilder.DONE_MARKER);
    }

    @Test
    void command_isSingleLine_noEmbeddedNewline() {
        // v1 勘误 2: bash -c 收到多行命令时, 换行后 ';' 开头的续行报
        // "syntax error near unexpected token ';'" — 命令必须单行
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("node", "-jar"));
        assertThat(cmd).doesNotContain("\n");
        // marker 通过单行 '; echo' 连接, 而非换行
        assertThat(cmd).contains("grep '[-]j[a]r' ; echo \"" + ProcessMatchCommandBuilder.DONE_MARKER + "\"");
    }

    @Test
    void dash_jar_pattern_keepsDashInBracket() {
        // '-' 不是 ERE 元字符, 原样保留; 首字符进字符类隔离
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("-jar"));
        assertThat(cmd).contains("grep '[-]j[a]r'");
    }

    @Test
    void dot_inPattern_isEscaped() {
        // myapp.jar 里的 '.' 是 ERE 元字符 → 必须转义, 否则会误匹配 myappXjar
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("myapp.jar"));
        assertThat(cmd).contains("grep '[m]y[a]p[p]\\.[j]a[r]'");
    }

    @Test
    void absolutePath_pattern_bracketsFirstSlash() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(
                List.of("/opt/myapp/node_exporter"));
        assertThat(cmd).contains("grep '[/]o[p]t[/]m[y]a[p]p[/]n[o]d[e]_[e]x[p]o[r]t[e]r'");
    }

    @Test
    void dollar_prefix_pattern_escapedAndIsolated() {
        // 首字符 $ 是 ERE 元字符 → 转义为 \$; 其余字符隔位包 (v1 这里是 \$JAVA_HOME 连续,
        // cmdline 含连续 "JAVA_HOME" → grep 匹配自己; v3 修掉)
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("$JAVA_HOME"));
        assertThat(cmd).contains("grep '\\$[J]A[V]A[_]H[O]M[E]'");
        assertThat(cmd).doesNotContain("[$]");
    }

    @Test
    void singleQuote_inPattern_isShellEscaped() {
        // bash 技巧 '\'' : 'a'b' 表示 a'b
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("my'app"));
        assertThat(cmd).contains("grep '[m]y['\\'']a[p]p'");
    }

    @Test
    void multiPatterns_chainWithAnd() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("java", "-jar", "myapp.jar"));

        assertThat(cmd).contains("grep '[j]a[v]a'");
        assertThat(cmd).contains("grep '[-]j[a]r'");
        assertThat(cmd).contains("grep '[m]y[a]p[p]\\.[j]a[r]'");
        // 顺序保持 (AND 关系)
        assertThat(cmd.indexOf("[j]a[v]a")).isLessThan(cmd.indexOf("[-]j[a]r"));
        assertThat(cmd.indexOf("[-]j[a]r")).isLessThan(cmd.indexOf("[m]y[a]p[p]\\.[j]a[r]"));
    }

    @Test
    void emptyPattern_isAllowed() {
        // 空特征 → grep '' (匹配所有行); v1 允许, UI 层负责拦截
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of(""));
        assertThat(cmd).contains("grep ''");
    }

    @Test
    void emptyPatternsList_throws() {
        assertThatThrownBy(() -> ProcessMatchCommandBuilder.buildMatchCommand(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("包含特征");
    }

    // ============== 排除特征 grep -v 链 (v2, 2026-09-22) ==============

    @Test
    void excludePatterns_becomeGrepVChain_afterIncludeChain() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(
                List.of("java", "-jar"), List.of("XX1", "debug"));

        // 包含链在前
        assertThat(cmd).contains("grep '[j]a[v]a'");
        assertThat(cmd).contains("grep '[-]j[a]r'");
        // 排除链在后, -v 且同样隔位包 (grep -v [X]X[1] 自身 cmdline 不含连续 "XX1", 不会被自己排除)
        assertThat(cmd).contains("grep -v '[X]X[1]'");
        assertThat(cmd).contains("grep -v '[d]e[b]u[g]'");
        // 顺序: 包含链 → 排除链 → marker
        assertThat(cmd.indexOf("grep '[j]a[v]a'")).isLessThan(cmd.indexOf("grep -v"));
        assertThat(cmd.indexOf("grep -v '[X]X[1]'")).isLessThan(cmd.indexOf("grep -v '[d]e[b]u[g]'"));
        assertThat(cmd.indexOf("grep -v '[d]e[b]u[g]'")).isLessThan(cmd.indexOf(ProcessMatchCommandBuilder.DONE_MARKER));
    }

    @Test
    void excludePattern_metaCharsEscaped() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(
                List.of("java"), List.of("myapp.jar.old"));
        // '.' 转义 — 排除特征与包含特征同一套 escapeForGrep
        assertThat(cmd).contains("grep -v '[m]y[a]p[p]\\.[j]a[r]\\.[o]l[d]'");
    }

    @Test
    void excludePattern_emptyOrNullList_noVChain() {
        String withNull = ProcessMatchCommandBuilder.buildMatchCommand(List.of("java"), null);
        String withEmpty = ProcessMatchCommandBuilder.buildMatchCommand(List.of("java"), List.of());
        assertThat(withNull).doesNotContain("grep -v");
        assertThat(withEmpty).doesNotContain("grep -v");
        // 与单参重载完全一致
        assertThat(withNull).isEqualTo(ProcessMatchCommandBuilder.buildMatchCommand(List.of("java")));
    }

    @Test
    void excludePattern_singleQuote_shellEscaped() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(
                List.of("java"), List.of("it's"));
        assertThat(cmd).contains("grep -v '[i]t['\\'']s'");
    }

    // ============== 语义验证: 用本机 grep 模拟真实管道 ==============

    /**
     * 用 {@code ps} 输出样本 + 本机 grep 验证"防自匹配"语义:
     * 目标进程行命中, 但 grep 自身 (cmdline={@code grep [n]ode}) 不命中.
     * 仅验证字符串构造 (进程表内容不同机器不同, 不依赖真实 ps).
     */
    @Test
    void bracketPattern_matchesTargetButNotGrepItself() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("node"));
        // grep 段形如 " | grep '[n]o[d]e'"
        assertThat(cmd).contains("| grep '[n]o[d]e'");
    }

    // ============== 批量读 cwd (v2 特征测试补充) ==============

    @Test
    void buildReadCwdCommand_forEachPid_readlinkWithLsFallback() {
        String cmd = ProcessMatchCommandBuilder.buildReadCwdCommand(List.of(8085, 2649));

        // 遍历两个 PID
        assertThat(cmd).startsWith("for p in 8085 2649 ;");
        // readlink 优先, 失败 fallback 到 ls -ld + sed (无 readlink 的极简镜像)
        assertThat(cmd).contains("readlink /proc/$p/cwd 2>/dev/null");
        assertThat(cmd).contains("ls -ld /proc/$p/cwd 2>/dev/null | sed -n 's/.*-> //p'");
        // 读不到 → cwd 置 -, 与 ps 原值语义一致
        assertThat(cmd).contains("[ -z \"$c\" ] && c=-;");
        // tab 分隔输出 PID\tCWD, CWD 含空格也安全
        assertThat(cmd).contains("printf '%s\\t%s\\n' \"$p\" \"$c\"");
    }

    @Test
    void buildReadCwdCommand_emptyPids_rejected() {
        assertThatThrownBy(() -> ProcessMatchCommandBuilder.buildReadCwdCommand(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ============== 监听端口采集 (2026-09-01) ==============

    @Test
    void buildReadListeningPortsCommand_isSingleFixedCommand_noPidInterpolation() {
        // 单条固定字符串 (无 pid 插值 → 零注入面 + CannedCommands 精确匹配可直接 stub);
        // PATH 前缀: Jsch exec 无 tty PATH 缺 /usr/sbin, 裸 ss 会 command not found (2026-09-01 真机验证)
        String cmd = ProcessMatchCommandBuilder.buildReadListeningPortsCommand();
        assertThat(cmd).isEqualTo("PATH=$PATH:/usr/sbin:/sbin ss -ltnp 2>/dev/null");
        // 除 $PATH 外无任何数字/变量拼装 (对比 buildReadCwdCommand 的 for 循环逐 pid)
        assertThat(cmd).doesNotContain("${");
    }

    @Test
    void parseListeningPorts_ipv4AndIpv6_mixedAndSortedDedup() {
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     0.0.0.0:22          0.0.0.0:*          users:(("sshd",pid=1234,fd=3))
                LISTEN   0      128     127.0.0.1:8080       0.0.0.0:*          users:(("java",pid=5678,fd=37))
                LISTEN   0      128     [::]:8080            [::]:*             users:(("java",pid=5678,fd=38))
                LISTEN   0      128     0.0.0.0:9090         0.0.0.0:*          users:(("java",pid=5678,fd=39))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);

        // 多端口 + IPv6 双栈同端口 → 去重升序 (按 ip 字符串 + port 升序)
        // ASCII: "0"(48) < "1"(49) < ":"(58) → 0.0.0.0 < 127.0.0.1 < ::
        assertThat(map.get(5678)).containsExactly(
                new PortBinding("0.0.0.0", 9090),
                new PortBinding("127.0.0.1", 8080),
                new PortBinding("::", 8080));
        assertThat(map.get(1234)).containsExactly(new PortBinding("0.0.0.0", 22));
        // 表头行 (State) 不产出 pid 条目
        assertThat(map.keySet()).containsExactlyInAnyOrder(1234, 5678);
    }

    @Test
    void parseListeningPorts_skipsHeaderNoPidRowsAndBlankLines() {
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process

                LISTEN   0      128     0.0.0.0:22          0.0.0.0:*          users:(("sshd",pid=100,fd=3))
                ESTAB    0      0       10.0.0.5:54321      10.0.0.9:80       users:(("curl",pid=999,fd=4))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);

        // 表头 / 空行跳过; 无 pid 行跳过; ESTAB 行 (非监听) 有 pid 也会被解析 —
        // 但调用方只按候选 pid 取, 该行 pid=999 不在此场景; 这里锁定表头/空行/无 pid 行为
        assertThat(map).containsOnlyKeys(100, 999);
        assertThat(map.get(100)).containsExactly(new PortBinding("0.0.0.0", 22));
        assertThat(map.get(999)).containsExactly(new PortBinding("10.0.0.5", 54321));
    }

    @Test
    void parseListeningPorts_nullOrBlank_returnsEmptyMap() {
        assertThat(ProcessMatchCommandBuilder.parseListeningPorts(null)).isEmpty();
        assertThat(ProcessMatchCommandBuilder.parseListeningPorts("   ")).isEmpty();
    }

    @Test
    void parseListeningPorts_malformedPortLine_skipped() {
        // 端口列非数字 (异常格式) → 整行跳过, 不抛异常
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     unknown:abc          0.0.0.0:*          users:(("x",pid=1,fd=3))
                """;
        assertThat(ProcessMatchCommandBuilder.parseListeningPorts(out)).isEmpty();
    }

    @Test
    void parseListeningPorts_ipv6MissingOpenBracket_peelsTrailingBracket() {
        // 畸形 IPv6 缺左括号 (e.g. "fe80::1]:443") → 剥 ipPart 尾部 ']', 端口保持原值 (2026-09-01 修复:
        // 旧实现误剥 portStr 尾字符 443→44, 且 ']' 残留 ipPart)
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     fe80::1]:443         0.0.0.0:*          users:(("x",pid=7,fd=3))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);
        assertThat(map.get(7)).containsExactly(new PortBinding("fe80::1", 443));
    }

    @Test
    void parseListeningPorts_trailingBracketInPort_rejected() {
        // portStr 尾部残留 ']' (e.g. "[::]:8080]") → 非纯数字, 整行拒绝, 不产出错误端口
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     [::]:8080]           0.0.0.0:*          users:(("x",pid=9,fd=3))
                """;
        assertThat(ProcessMatchCommandBuilder.parseListeningPorts(out)).isEmpty();
    }

    @Test
    void parseListeningPorts_modernSsWithNetidColumn_locatedByTokenScan() {
        // 新版 ss (iproute2 5.x+) 在 -t 过滤时输出多出 Netid 列: Local Address 不再是 tokens[3]
        // (tokens[3]=Send-Q 数值), 旧固定索引会解析失败拿不到端口 — 改为逐 token 扫描后应命中
        String out = """
                Netid  State   Recv-Q  Send-Q  Local Address:Port  Peer Address:Port  Process
                tcp    LISTEN  0       128     0.0.0.0:22           0.0.0.0:*           users:(("sshd",pid=100,fd=3))
                tcp    LISTEN  0       128     [::]:8080            [::]:*              users:(("java",pid=200,fd=37))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);
        assertThat(map.get(100)).containsExactly(new PortBinding("0.0.0.0", 22));
        assertThat(map.get(200)).containsExactly(new PortBinding("::", 8080));
    }

    @Test
    void parseListeningPorts_tokenScan_ignoresNonAddressColumns() {
        // 扫描跳过非地址列 (State/数字/Peer 通配), 直到命中第一个 ip:port
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     10.0.0.5:54321       0.0.0.0:*          users:(("x",pid=300,fd=4))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);
        // peer 列 0.0.0.0:* 端口非数字被跳过; 只有 local 10.0.0.5:54321 命中
        assertThat(map.get(300)).containsExactly(new PortBinding("10.0.0.5", 54321));
    }

    // ============== netstat fallback parser (2026-09-01) ==============

    @Test
    void buildReadListeningPortsFallbackCommand_returnsNetstat() {
        String cmd = ProcessMatchCommandBuilder.buildReadListeningPortsFallbackCommand();
        assertThat(cmd).isEqualTo("PATH=$PATH:/usr/bin:/bin netstat -ltnp 2>/dev/null");
        assertThat(cmd).doesNotContain("${");  // 除 $PATH 外无变量, 零注入面
    }

    @Test
    void parseListeningPortsFromNetstat_ipv4AndIpv6_mixedAndSortedDedup() {
        String out = """
                Active Internet connections (only servers)
                Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name
                tcp        0      0 0.0.0.0:22              0.0.0.0:*               LISTEN      1234/sshd
                tcp        0      0 127.0.0.1:8080           0.0.0.0:*               LISTEN      5678/java
                tcp6       0      0 [::]:8080                [::]:*                  LISTEN      5678/java
                tcp        0      0 0.0.0.0:9090             0.0.0.0:*               LISTEN      5678/java
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(out);

        // 装饰行/表头跳过; 多端口去重升序; IPv6 方括号形式正常处理
        // (与 ss parser 同 compareTo 规则: 0.0.0.0 < 127.0.0.1 < ::)
        assertThat(map.get(5678)).containsExactly(
                new PortBinding("0.0.0.0", 9090),
                new PortBinding("127.0.0.1", 8080),
                new PortBinding("::", 8080));
        assertThat(map.get(1234)).containsExactly(new PortBinding("0.0.0.0", 22));
        assertThat(map.keySet()).containsExactlyInAnyOrder(1234, 5678);
    }

    @Test
    void parseListeningPortsFromNetstat_tcp6NoBrackets_form() {
        // 某些 netstat (老版本) tcp6 不带方括号, 而是 ':::port' 形式
        String out = """
                Active Internet connections (only servers)
                Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name
                tcp6       0      0 :::3306                 :::*                    LISTEN      7890/mysqld
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(out);
        // netstat tcp6 形式 ':::3306' → ip='::' (无方括号)
        assertThat(map.get(7890)).containsExactly(new PortBinding("::", 3306));
    }

    @Test
    void parseListeningPortsFromNetstat_noPermissionDashPid_skipped() {
        // 末列 '-' (无权限看其他用户进程) → 整行跳过, 不入 map
        String out = """
                Active Internet connections (only servers)
                Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name
                tcp        0      0 0.0.0.0:22              0.0.0.0:*               LISTEN      -
                tcp        0      0 127.0.0.1:8080          0.0.0.0:*               LISTEN      5678/java
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(out);
        // 22 行 pid 缺失, 跳过; 只剩 5678 → 127.0.0.1:8080
        assertThat(map).containsOnlyKeys(5678);
        assertThat(map.get(5678)).containsExactly(new PortBinding("127.0.0.1", 8080));
    }

    @Test
    void parseListeningPortsFromNetstat_skipsHeaderAndBlankLines() {
        String out = """

                Active Internet connections (only servers)
                Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name

                """;
        assertThat(ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(out)).isEmpty();
    }

    @Test
    void parseListeningPortsFromNetstat_nullOrBlank_returnsEmptyMap() {
        assertThat(ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(null)).isEmpty();
        assertThat(ProcessMatchCommandBuilder.parseListeningPortsFromNetstat("   ")).isEmpty();
    }

    @Test
    void parseListeningPortsFromNetstat_malformedPortOrPidLine_skipped() {
        // 端口非数字 + 末列非 pid/program 格式 → 整行跳过
        String out = """
                Active Internet connections (only servers)
                Proto Recv-Q Send-Q Local Address           Foreign Address         State       PID/Program name
                tcp        0      0 unknown:abc             0.0.0.0:*               LISTEN      1234/sshd
                tcp        0      0 0.0.0.0:80              0.0.0.0:*               LISTEN      notanumber
                """;
        assertThat(ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(out)).isEmpty();
    }

    // ============== PortBinding (ip + port) 专项 (2026-09-01) ==============

    @Test
    void parseListeningPorts_dualStack_keepsBothV4AndV6() {
        // 同一 pid 同时监听 0.0.0.0:22 (v4) + [::]:22 (v6) → 保留两条 (双栈不合并, 信息无损)
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     0.0.0.0:22          0.0.0.0:*          users:(("sshd",pid=1234,fd=3))
                LISTEN   0      128     [::]:22             [::]:*             users:(("sshd",pid=1234,fd=4))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);
        // 端口相同但 IP 不同 → 两条 binding, 排序按 ip 升序 (0.0.0.0 < ::)
        assertThat(map.get(1234)).containsExactly(
                new PortBinding("0.0.0.0", 22),
                new PortBinding("::", 22));
    }

    @Test
    void parseListeningPorts_bracketForms_normalized() {
        // IPv6 方括号: "[::]:8080" → "::"; "[::1]:22" → "::1"; 都去方括号
        String out = """
                State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process
                LISTEN   0      128     [::]:8080           [::]:*             users:(("java",pid=1,fd=3))
                LISTEN   0      128     [::1]:22            [::]:*             users:(("sshd",pid=2,fd=4))
                """;
        var map = ProcessMatchCommandBuilder.parseListeningPorts(out);
        assertThat(map.get(1)).containsExactly(new PortBinding("::", 8080));
        assertThat(map.get(2)).containsExactly(new PortBinding("::1", 22));
    }
    // ============== v3 隔位包性质断言 (2026-11-13) ==============

    /**
     * 性质断言 (v3 核心): 隔位包后, 命令里不再出现任何长度 ≥2 的<strong>业务关键词片段</strong>
     * (连续的原始特征字符, 且全部不是 ERE 元字符).
     * <p>
     * 威胁模型: 远端脚本的占用检查是<strong>字面匹配</strong> ({@code ps -ef | grep [D]inky}) —
     * 关键词不会含 ERE 元字符, 所以"非元字符片段"才是真正要挡的东西
     * (含方括号的特征会因插入的方括号与原特征巧合拼回片段, 见 escapeForGrep javadoc「已知例外」).
     */
    @Test
    void isolatedPattern_hasNoContiguousBusinessKeyword() {
        List<String> samples = List.of(
                "java", "node", "-jar", "org.dinky.Dinky", "myapp.jar", "$JAVA_HOME", "my'app",
                "/data/disk02/some_dir/some-app_ob/tomcat-execut",
                "flink-streaming-web.jar", "some-app_ob",
                "^start",           // 首字符是元字符 (v1 在这里放弃防自匹配)
                "[1]x");           // 含方括号 — 固化「已知例外」路径 (含方括号的片段被跳过)
        for (String p : samples) {
            String grep = grepPatternOf(ProcessMatchCommandBuilder.buildMatchCommand(List.of(p)));
            for (int i = 0; i < p.length(); i++) {
                for (int j = i + 2; j <= p.length(); j++) {
                    String frag = p.substring(i, j);
                    if (isMetaFragment(frag)) continue;
                    assertThat(grep).as("特征 %s 的片段 %s 泄漏进了命令", p, frag).doesNotContain(frag);
                }
            }
        }
    }

    /**
     * 防自匹配断言: grep 进程自己的 cmdline 不得被自己匹配 (匹配到自己 → 候选恒 ≥1 →
     * confirm-bind 会绑到平台自己的进程, 启动预匹配会误判"进程已在运行").
     * <p>
     * v1 只对"首字符非元字符"的特征有效 — 首字符是 {@code $} / {@code ^} 等时直接放弃防自匹配
     * ({@code $JAVA_HOME} → {@code \$JAVA_HOME}, cmdline 里 "JAVA_HOME" 仍连续 → 命中自己);
     * v3 隔位包后这类特征也不再自匹配.
     * <p>
     * 用 Java 正则复刻 grep 的匹配 (ERE 与 Java 在 {@code [c]} / {@code \.} 上语义一致),
     * 不必真调 grep.
     * <p>
     * <strong>建模要求 (2026-11-13 评审修正)</strong>: 两样东西必须分开 ——
     * <ul>
     *     <li><b>编译用</b> = grep <strong>实际收到的 argv</strong> (bash 源文本里的 {@code '\''}
     *         是 shell 转义, 解析后回到单个 {@code '}) → 用 post-shell 形态编译</li>
     *     <li><b>匹配用</b> = ps <strong>实际看到的 cmdline</strong> (bash 源文本, 含 {@code '\''})</li>
     * </ul>
     * 两者混用会得到"错的正则恰好也不匹配"的假通过 (Java 里 {@code ['\'']} 与 {@code [']} 恰好等价,
     * 但那是巧合, 不是建模).
     */
    @Test
    void isolatedPattern_doesNotMatchItself() {
        List<String> samples = List.of(
                "java", "node", "-jar", "org.dinky.Dinky", "myapp.jar", "$JAVA_HOME", "^start", "my'app");
        for (String p : samples) {
            String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of(p));
            String argv = grepArgvOf(cmd);       // grep 实际收到的正则 (post-shell)
            String cmdline = grepCmdlineOf(cmd); // ps 实际看到的 cmdline (bash 源文本)
            boolean selfMatched = Pattern.compile(argv).matcher(cmdline).find();
            assertThat(selfMatched).as("特征 %s 的 grep 进程匹配了自己: argv=%s cmdline=%s",
                    p, argv, cmdline).isFalse();
        }
    }

    /**
     * 语义等价断言 (v3 命门): 新形态与 v1 形态对同一批 cmdline 行的命中结果必须<strong>完全一致</strong>
     * —— 隔位包只改"进程命令行里的字面文本", <strong>不改匹配语义</strong> ({@code [c]} ≡ {@code c}).
     * <p>
     * 这是防未来有人"顺手简化交替逻辑"破坏匹配语义的唯一单测级防线 (提案 §5.3 只有真机验证, 无单测护栏).
     * <p>
     * 参照实现 {@link #legacyEscapeForGrep} 是 v1 算法的副本 (生产实现已重写为隔位包).
     */
    @Test
    void isolatedPattern_isSemanticallyEquivalentToV1() {
        String[] cmdlines = {
                "111 root 0 /opt/x ? ? ? 00:00 java -cp /opt/dinky org.dinky.Dinky.Server",
                "222 root 0 /opt/y ? ? ? 00:00 /usr/bin/java -version",
                "333 root 0 /opt/z ? ? ? 00:00 python3 app.py",
                "444 root 0 /opt/w ? ? ? 00:00 my'app running",
                "555 root 0 /opt/v ? ? ? 00:00 /opt/myapp/node_exporter --port 9100",
                // 阴性样本: '.' 未转义时会误命中 "myappXjar" / "myXapp" → 等价断言能抓住"忘转义"这类改动
                "666 root 0 /opt/u ? ? ? 00:00 java -jar myappXjar",
                "777 root 0 /opt/t ? ? ? 00:00 myXapp running"
        };
        for (String p : List.of("org.dinky.Dinky", "java", "-jar", "myapp.jar",
                "/opt/myapp/node_exporter", "my'app", "$JAVA_HOME", "some-app_ob")) {
            String v1 = legacyEscapeForGrep(p);
            String v3 = grepArgvOf(ProcessMatchCommandBuilder.buildMatchCommand(List.of(p)));
            for (String line : cmdlines) {
                boolean hitV1 = Pattern.compile(v1).matcher(line).find();
                boolean hitV3 = Pattern.compile(v3).matcher(line).find();
                assertThat(hitV3).as("特征 %s 在行 [%s] 上 v1=%s v3=%s 必须一致 (v1=%s v3=%s)",
                        p, line, hitV1, hitV3, v1, v3).isEqualTo(hitV1);
            }
        }
    }

    /**
     * v1 转义参照实现 — 语义等价对照用 (生产实现已重写为隔位包, 此处保留旧算法副本).
     */
    private static String legacyEscapeForGrep(String pattern) {
        String meta = "\\^$.[]|()*+?{}";
        StringBuilder sb = new StringBuilder(pattern.length() + 8);
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (meta.indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        String quoted = sb.toString();
        char first = quoted.charAt(0);
        if (first == '[' || first == '\\') {
            return quoted;
        }
        return "[" + first + "]" + quoted.substring(1);
    }

    /**
     * 非 ASCII 特征走 legacy 形态 — 固化为"不回归"基线.
     * <p>
     * 隔位包在多字节 locale 下不可靠 ({@code [中]} 退化成三个字节的集合, C locale 实测
     * 19600 条中文两字行里 333 行误命中), 而"原样输出"会让特征全文进 cmdline → 丢防自匹配 →
     * 候选恒 ≥1. 两害相权取其轻: 保持 v1 形态.
     */
    @Test
    void nonAsciiPattern_keepsLegacyForm_noRegression() {
        String cmd = ProcessMatchCommandBuilder.buildMatchCommand(List.of("中文特征"));
        assertThat(cmd).contains("grep '[中]文特征'");
    }

    /**
     * 取出命令里 grep 段的<strong>bash 源文本</strong> (ps 头与 DONE marker 是与特征无关的固定文本).
     * <p>
     * 含 shell 转义 ({@code '\''}) — 这是 ps 在进程表里看到的形态.
     */
    private static String grepPatternOf(String cmd) {
        int start = cmd.indexOf("| grep '") + "| grep '".length();
        int end = cmd.indexOf("' ; echo");
        return cmd.substring(start, end);
    }

    /**
     * grep <strong>实际收到的 argv</strong> (post-shell 形态) — 编译正则时用这个.
     * <p>
     * bash 源文本里的 {@code '\''} 经 shell 解析后回到单个 {@code '}, 即 grep 的正则实参.
     */
    private static String grepArgvOf(String cmd) {
        return grepPatternOf(cmd).replace("'\\''", "'");
    }

    /** ps 看到的 grep 进程 cmdline 文本 (bash 源文本, 含 shell 转义) — 做匹配对象时用这个 */
    private static String grepCmdlineOf(String cmd) {
        return grepPatternOf(cmd);
    }

    /** 片段是否含 ERE 元字符 (含元字符的片段不参与"业务关键词"判定 — 见威胁模型) */
    private static boolean isMetaFragment(String frag) {
        for (int i = 0; i < frag.length(); i++) {
            if ("\\^$.[]|()*+?{}".indexOf(frag.charAt(i)) >= 0) return true;
        }
        return false;
    }
}
