package io.github.alablan.stoneplus.process.command;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 进程纳管 — 启动命令构造器.
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §6.1} — 两条路径.
 *
 * <h2>路径 1: 单行无 shell 元字符</h2>
 * 适用 {@code java -jar myapp.jar} / {@code bash /opt/app/start.sh} / {@code redis-server --port 6379}.
 * <pre>{@code
 *   bash -lc '. $HOME/.bashrc >/dev/null 2>&1 || true; cd <deploy_path> && ( setsid <exec_start> > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'
 * }</pre>
 * <p>
 * 外层 {@code bash -lc} = 非交互登录 shell (读 /etc/profile + ~/.bash_profile) — SSH exec 裸传是
 * 非登录 shell 读不到 profile, 启动脚本依赖的 JAVA_HOME 等环境变量会缺失; 套登录 shell 后 exec_start
 * 可直接使用登录环境, 无需 source 链. 2026-09-10 起再手动 source ~/.bashrc 补齐
 * "~/.bash_profile 不 source .bashrc" 的机器 (见 {@link #BASHRC_PRELUDE}).
 * <p>
 * 调试启动模式 (2026-09-10): {@code > /dev/null} 换成 {@code > <deploy_path>/.stoneplus-debug-start.log}
 * (覆盖写), 排障时保留控制台输出; 正常模式保持 /dev/null 零磁盘维护成本.
 * <p>
 * 特点: 子 shell 双 fork (v1 勘误 6) — 外层 bash 无存活子进程立即返回, 业务进程被 init 收养
 * (PPID=1), ps 里无 bash wrapper, 特征匹配零干扰; exec 通道立即 EOF, 不超时.
 * <p>
 * 判定: {@code exec_start} 不含 {@code \n} 且不含 {@code | & ; < > $ \ ` " ' ( )} 任意一个 → 路径 1.
 *
 * <h2>路径 2: 多行 / 含 shell 元字符 (heredoc 落地)</h2>
 * <pre>{@code
 *   cat > /tmp/sp_<uuid>.sh <<'__STONE_PLUS_DANGER_DO_NOT_USE_<uuid>__'
 *   rm -f -- "$0"
 *   . $HOME/.bashrc >/dev/null 2>&1 || true
 *   cd <deploy_path> || exit 1
 *   <exec_start verbatim>
 *   __STONE_PLUS_DANGER_DO_NOT_USE_<uuid>__
 *   chmod +x /tmp/sp_<uuid>.sh
 *   cd <deploy_path> && ( setsid bash -lc /tmp/sp_<uuid>.sh > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED
 * }</pre>
 * <p>
 * 特点: bash wrapper cmdline 只有 {@code bash -lc /tmp/sp_<uuid>.sh}, 不含脚本内容 → 特征匹配不被 wrapper 污染;
 * {@code -lc} 使脚本在登录 shell 里执行, 可读 profile 拿登录环境; .bashrc source 注入在脚本首部
 * (wrapper cmdline 仍只有路径). <strong>自删语义 (2026-09-10 竞态修复)</strong>: 脚本第一行
 * {@code rm -f -- "$0"} — bash 打开脚本后持有 fd, unlink 不影响后续读取; 不可用外层 trap EXIT
 * 清理 (外层 fork 完后台子进程立即收尾, trap rm 与内层 bash 打开文件存在必输的时序竞争,
 * 真实主机实证 "No such file or directory").
 * <p>
 * <strong>cwd 契约 (2026-11-10 修复)</strong>: 脚本内 prelude 之后立即
 * {@code cd <deploy_path> || exit 1} — 远端 ~/.bashrc 若写了 cd (生产真实存在),
 * source 会把外层 wrapper 的 {@code cd <deploy_path>} 覆盖掉, execStart 的相对路径
 * 全部失效 (新疆集群 START_NO_MATCH_TIMEOUT 实证). 唯有 prelude 之后在脚本内补 cd
 * 才能覆盖它; {@code || exit 1} 保证 cd 失败不执行用户命令 (错误 cwd 下执行比失败
 * 更难排查). 修复后路径 1 / 路径 2 的脚本内 cwd 语义统一 = deployPath, 与
 * {@code ProcessStopCommandBuilder} 自定义 exec_stop 的 cd 语义对齐.
 *
 * <h2>为什么不用 {@code bash -c '<exec_start>'}</h2>
 * {@code bash -c} 的 wrapper cmdline 含脚本内容, 特征词会同时匹配 wrapper + 实际进程, 对简单命令无解.
 * heredoc 路径把脚本落到文件, wrapper cmdline 只有路径, 彻底消解 bash -c 的特征污染.
 *
 * <h2>为什么用子 shell 双 fork ({@code ( setsid ... & exit 0 )})</h2>
 * 实测非交互 bash 在 SSH exec 通道下命令自然结束时会等待存活的后台子进程:
 * <ul>
 *     <li>{@code ... & echo STARTED} → bash wrapper 伴随长驻进程永久存活, ps 出现
 *     {@code bash -c cd <path> && setsid ...} 包装进程 → 特征子串匹配候选 +1 → 无法 confirm-bind;
 *     exec 通道等不到 EOF → 5s 超时</li>
 *     <li>{@code ... & exit 0} (主 shell 内) → 同样等待, 无效 (实测)</li>
 *     <li>{@code ( ... & exit 0 )} → 子 shell 收到内建 exit 强制退出<strong>不等待</strong>后台作业;
 *     外层 bash 唯一子进程 (子 shell) 立即退出 → bash 无存活子进程 → 立即返回; 业务进程变孙进程
 *     (PPID=1, 完全脱管)</li>
 * </ul>
 *
 * <h2>{@code deploy_path} 由硬约束保证安全</h2>
 * v1 CRUD 阶段 {@code ProcessManagedServiceImpl.DEPLOY_PATH_INVALID} 黑名单校验 deploy_path
 * 不含空格 / shell 元字符. 启动时不再 shellQuote, 直接拼接到 {@code cd <deploy_path>}.
 *
 * @author Yanglf
 */
public final class ProcessStartCommandBuilder {

    /**
     * 调试启动模式日志文件名 (部署目录下, 隐藏文件).
     * <p>
     * 仅 debug 启动时业务进程的 stdout/stderr 重定向到此文件 (<strong>覆盖写</strong>,
     * 只保留最近一次调试启动的输出); 正常启动仍走 {@code > /dev/null}.
     * 前端「查看启动日志」通过文件管理 PROCESS_DEPLOY scope 打开 (scope root 即部署目录).
     */
    public static final String DEBUG_LOG_NAME = ".stoneplus-debug-start.log";

    /**
     * .bashrc 注入前缀 (2026-09-10 鲁棒性增强) — 在登录 shell 基础上手动 source ~/.bashrc.
     * <p>
     * {@code bash -lc} 只读 /etc/profile + ~/.bash_profile, 不保证读到 ~/.bashrc
     * (RHEL 默认 .bash_profile 会 source 它, 用户自建的不一定). 已知局限: Ubuntu/Debian
     * 默认 .bashrc 开头有交互守卫 ({@code case $- in *i*) ;; *) return;; esac}),
     * 非交互 source 会直接 return — 属"尽力而为"而非银弹; 输出全部丢弃 (2>/dev/null),
     * .bashrc 里的 stty/echo 噪音不会污染启动输出.
     */
    private static final String BASHRC_PRELUDE = ". $HOME/.bashrc >/dev/null 2>&1 || true";

    /**
     * 路径 2 触发条件: 含以下任一字符 → 必须走 heredoc.
     * <p>
     * 元字符全集 (SPEC §6.1 路径 1 判定): {@code | & ; < > $ \ ` " ' ( )} + 换行.
     */
    private static final Pattern PATH2_TRIGGER = Pattern.compile("[\\n|&;<>$\\\\`\"'()]");

    /**
     * 路径 2 heredoc marker 前缀 (32 字节 UUID + 醒目字符串, 抗碰撞).
     */
    private static final String HEREDOC_MARKER_PREFIX = "__STONE_PLUS_DANGER_DO_NOT_USE_";

    private ProcessStartCommandBuilder() {
        // 静态工具类
    }

    /**
     * 构造启动命令 (正常模式 — stdout/stderr 丢弃, 向后兼容入口).
     *
     * @see #buildStartCommand(String, String, boolean)
     */
    public static String buildStartCommand(String deployPath, String execStart) {
        return buildStartCommand(deployPath, execStart, false);
    }

    /**
     * 构造启动命令.
     *
     * @param deployPath 部署目录 (CRUD 层已校验不含空格 / shell 元字符, 调用方直接信任)
     * @param execStart  启动命令 (entry_mode=pending 时必填)
     * @param debugStart 调试启动模式 — true 时业务进程的 stdout/stderr 重定向到
     *                   {@code <deployPath>/}{{@link #DEBUG_LOG_NAME}} (覆盖写), 供排障查看;
     *                   false 时 {@code > /dev/null} 丢弃 (默认, 零磁盘维护成本)
     * @return 完整 SSH 命令 (exec 入口期望 = exit 立即返 0, 后续在客户端等宽限期)
     * @throws IllegalArgumentException execStart 为空 / 仅空白
     */
    public static String buildStartCommand(String deployPath, String execStart, boolean debugStart) {
        if (deployPath == null || deployPath.isBlank()) {
            throw new IllegalArgumentException("deployPath 不能为空");
        }
        if (execStart == null || execStart.isBlank()) {
            throw new IllegalArgumentException("execStart 不能为空");
        }

        // stdout/stderr 去向: 正常 = /dev/null 丢弃; 调试 = 部署目录日志文件 (覆盖写 >
        // 而非 >>, 文件大小 = 最近一次调试进程的输出量, 天然缓解长期运行膨胀)
        String outRedirect = debugStart
                ? "> " + debugLogPath(deployPath)
                : "> /dev/null";

        if (PATH2_TRIGGER.matcher(execStart).find()) {
            return buildPath2(deployPath, execStart, outRedirect);
        }
        return buildPath1(deployPath, execStart, outRedirect);
    }

    /**
     * 调试日志完整路径 — 规范化拼接, 不信任 deployPath 的斜杠形态 (2026-09-10 真实执行记录实证):
     * 用户可能填 {@code /opt/myapp} / {@code /opt/myapp/} / {@code /opt/myapp//}, 统一剥掉
     * <strong>全部</strong>尾部斜杠再拼, 保证永远输出单斜杠的规范路径.
     * 边界: deployPath = "/" (根目录) → 剥完为空串 → {@code /.stoneplus-debug-start.log}, 语义正确.
     * deployPath 已过 CRUD 黑名单校验 (无空格/元字符), 直接拼接安全.
     */
    public static String debugLogPath(String deployPath) {
        String base = deployPath.replaceAll("/+$", "");
        return base + "/" + DEBUG_LOG_NAME;
    }

    /**
     * 路径 1: 单行无元字符 — {@code cd <path> && ( setsid <exec> ... & exit 0 ) ; echo STARTED}.
     * <p>
     * <strong>子 shell 双 fork (v1 勘误 6, 重要)</strong>: 实测非交互 bash 在 SSH exec 通道下
     * 命令自然结束时<em>会等待存活的后台子进程</em> — {@code ... & echo STARTED} 形态下, bash
     * wrapper (cmdline 含完整启动命令) 会伴随长驻业务进程<strong>永久存活</strong>, 特征子串匹配
     * 把 wrapper 也命中 → 候选 +1 → 无法 confirm-bind; 同时 exec 通道等不到 EOF → 5s 超时.
     * <p>
     * 解决: 把 {@code setsid <exec> ...} 包进<strong>子 shell 并以 {@code exit 0} 收尾</strong> —
     * 子 shell 收到内建 {@code exit} 强制退出<em>不等待</em>后台作业; 子 shell 是外层 bash 的
     * 唯一子进程, 它立即退出后外层 bash 无存活子进程 → 立即返回; 业务进程变成孙进程被 init
     * 收养 (PPID=1, 完全脱管), ps 里不再出现 bash wrapper → 特征匹配零污染.
     * <p>
     * 尾部 {@code echo STARTED} 仍保留: 保证 stdout 有输出, channel 正常 EOF.
     */
    private static String buildPath1(String deployPath, String execStart, String outRedirect) {
        // 注意: deploy_path 是 CRUD 黑名单校验过的, 不需要 shellQuote
        // bash -lc (非交互登录 shell) 读 /etc/profile + ~/.bash_profile → execStart 可直接依赖
        // JAVA_HOME 等登录环境变量 (SSH exec 裸传是非登录 shell, 读不到 profile, startup.sh 会失败).
        // 2026-09-10 追加 .bashrc 注入前缀 — ~/.bash_profile 不 source ~/.bashrc 的机器上
        // 用户写在 .bashrc 里的 export 也能生效 (见 BASHRC_PRELUDE 注释的已知局限).
        // 引号安全: path1 判定已保证 execStart 不含单引号 (含 ' 会走 path2), deploy_path 无空格
        // 无元字符, prelude 也无单引号 → 整条命令内无单引号, 可安全用单引号包裹.
        // 双 fork 语义不变: 登录 bash 的唯一子进程是子 shell, exit 0 后立即返回, setsid 进程照旧被 init 收养.
        return "bash -lc '" + BASHRC_PRELUDE + "; cd " + deployPath
                + " && ( setsid " + execStart
                + " " + outRedirect + " 2>&1 < /dev/null & exit 0 ) ; echo STARTED'";
    }

    /**
     * 路径 2: 多行 / 含 shell 元字符 — heredoc 落地脚本.
     * <p>
     * marker 使用 32 字节 UUID + 醒目字符串, 即使并发跑多个 start 也几乎不可能碰撞.
     * <p>
     * 脚本结构: 自删 → .bashrc source → <strong>cd deployPath</strong> → execStart —
     * cd 必须在 prelude 之后 (覆盖 .bashrc 里的 cd)、execStart 之前 (相对路径基准),
     * 语义见类注释「cwd 契约」.
     */
    private static String buildPath2(String deployPath, String execStart, String outRedirect) {
        // 用 UUID 全名 (32 hex + 4 dash) 做 marker, 与 tmp 文件名共享 — 保证唯一性
        String uuid = UUID.randomUUID().toString();
        String tmpFile = "/tmp/sp_" + uuid + ".sh";
        String marker = HEREDOC_MARKER_PREFIX + uuid;

        // heredoc 用 quoted delimiter ('__STONE_PLUS_DANGER_...__') → 脚本里的 $ ` \ 等
        // 不被 shell 解释, 完全 verbatim 落盘.
        // 2026-09-10 竞态修复 (真实执行记录实证: 内层 bash 报 "No such file or directory"):
        // 旧设计把 rm 挂在外层 trap EXIT 上 — 外层 fork 完后台子进程就 echo STARTED 收尾,
        // trap rm 在微秒级触发; 而内层 bash -lc 要 fork→exec→读完 profile 链之后才打开
        // 脚本文件 (毫秒级), rm 几乎必赢 → 脚本被删后内层 open 失败, 启动永远失败.
        // 修复: 删除外层 trap, 改为脚本第一行自删 — bash 打开脚本后持有 fd, Linux 下
        // unlink 不影响后续读取; 且第一行无条件执行, 比 trap 更稳 (trap 可被用户脚本
        // 覆盖 / exec 替换 shell 后永不触发 → 泄漏).
        // 2026-09-10: 第二行注入 .bashrc source (与路径 1 外层 wrapper 前缀同语义) —
        // 放在脚本内而非 wrapper 上, 内层 bash cmdline 保持只有 /tmp 路径, 特征匹配零污染
        // 2026-11-10: prelude 之后补 cd deployPath — ~/.bashrc 里的 cd 会覆盖外层 wrapper
        // 的 cd <deployPath> (新疆集群 START_NO_MATCH_TIMEOUT 实证), 脚本内补 cd 才能覆盖它;
        // || exit 1 保证 cd 失败不执行用户命令. 修复后脚本内 cwd == deployPath, 与路径 1 对齐
        StringBuilder sb = new StringBuilder();
        sb.append("cat > ").append(tmpFile).append(" <<'").append(marker).append("'\n");
        sb.append("rm -f -- \"$0\"\n");
        sb.append(BASHRC_PRELUDE).append('\n');
        sb.append("cd ").append(deployPath).append(" || exit 1\n");
        sb.append(execStart);
        // execStart 可能不以 \n 结尾, 强制 heredoc 闭合前补换行
        if (!execStart.endsWith("\n")) sb.append('\n');
        sb.append(marker).append('\n');
        sb.append("chmod +x ").append(tmpFile).append('\n');
        // 关键: wrapper cmdline 只有 'bash -lc /tmp/sp_<uuid>.sh', 不含脚本内容
        // 子 shell 双 fork (v1 勘误 6): 同路径 1 — 子 shell exit 强制退出不等待后台作业,
        // 外层 bash 无存活子进程立即返回; setsid bash 变孙进程被 init 收养
        // bash -lc: 脚本在登录 shell 里执行, 可读 /etc/profile + ~/.bash_profile 拿到登录环境;
        // cmdline 仍是 'bash -lc /tmp/sp_<uuid>.sh' (只有路径), 不污染特征匹配
        sb.append("cd ").append(deployPath)
                .append(" && ( setsid bash -lc ").append(tmpFile)
                .append(" ").append(outRedirect).append(" 2>&1 < /dev/null & exit 0 ) ; echo STARTED");
        return sb.toString();
    }
}