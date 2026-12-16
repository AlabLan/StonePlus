package io.github.alablan.stoneplus.process.command;

import java.util.UUID;

/**
 * 进程纳管 — 停止命令构造器 (v4, 2026-10-26 JVM 驱动化).
 * <p>
 * <h2>与旧版 (v3 mega chain) 的关系</h2>
 * 旧版把「发信号 → 等 30s → 僵尸守卫 → 到点升级 KILL」压成一条远端 shell 字符串,
 * 控制流埋在远端, 轨迹靠 {@code echo} 反推, 45s exec 兜底超时掐断通道会把升级路径
 * 一起杀掉. v4 拆成 <strong>JVM 驱动的小命令循环</strong> (见 {@code ProcessStopSupport}):
 * <ol>
 *     <li>信号命令 (本类构造): {@code kill -TERM/-KILL [-P]} — 瞬时, 5s 级探测超时</li>
 *     <li>JVM 侧等死轮询 (复用 {@code ProcessHealthChecker.isAlive}, 僵尸检查单份实现)</li>
 *     <li>到点未死 → 升级 KILL 信号命令 (JVM 侧判定, 通道断不开升级路径)</li>
 * </ol>
 * 因此本类只剩两类产物: <strong>信号命令</strong> + <strong>自定义 exec_stop 的
 * heredoc 落地</strong>. 旧的 POSIX 等死循环 / 僵尸守卫字符串 / 升级分支全部删除
 * (逻辑等价上移到 JVM).
 *
 * <h2>登录环境与 cwd 契约</h2>
 * 自定义 {@code exec_stop} 脚本可能依赖 {@code JAVA_HOME} 等登录环境变量 —
 * SSH exec 裸传是非登录 shell 读不到 profile. 自定义脚本继续 heredoc 落地 +
 * {@code bash -lc} 登录 shell 执行 (脚本内注入 .bashrc prelude), 先
 * {@code cd <deployPath>} 再执行 (exec_stop 常用相对路径脚本). 信号命令
 * (kill) 无环境依赖, 不需要 wrapper.
 * <p>
 * <strong>cwd 契约 (2026-11-10 修复, 与启动路径 2 同步)</strong>: .bashrc prelude
 * 之后在脚本内补 {@code cd <deployPath> || exit 1} — 远端 ~/.bashrc 若写了 cd,
 * source 会把外层 wrapper 的 {@code cd <deployPath>} 覆盖掉, 脚本内的相对路径
 * 全部失效 (启动路径 2 同类问题, 新疆集群 START_NO_MATCH_TIMEOUT 实证).
 * deployPath 判空与外层 cd 对齐 (两参数重载 = 未知部署目录, 保持 SSH 默认 cwd
 * 的既有语义); {@code || exit 1} → cd 失败脚本退出不执行用户命令, 由 JVM 侧
 * isAlive → 升级 KILL 兜底. 修复后脚本内 cwd == deployPath, 与启动路径 1/2 对齐.
 *
 * <h2>组信号 vs 单进程信号 (保持不变)</h2>
 * PGID==P 用负号组信号 ({@code kill -TERM -P}, 子进程一并收到);
 * PGID≠P (非进程组长, 如「纳管已运行」入口) 降级单进程信号 ({@code kill -TERM P}),
 * 子进程残留由死后观察窗 (特征匹配) 兜住 — 候选&gt;0 即不标 STOPPED.
 *
 * @author Yanglf
 */
public final class ProcessStopCommandBuilder {

    /** exec_stop 中的 mainPid 占位符 */
    public static final String MAIN_PID_PLACEHOLDER = "${MAIN_PID}";

    /** heredoc marker 前缀 (32 字节 UUID + 醒目字符串, 抗碰撞) — 与启动路径 2 同风格 */
    private static final String HEREDOC_MARKER_PREFIX = "__STONE_PLUS_DANGER_DO_NOT_USE_";

    /**
     * .bashrc 注入前缀 — 与 {@link ProcessStartCommandBuilder} 启动侧同语义 (2026-09-10 对称性).
     * start 能找到的登录环境变量, exec_stop 停止脚本同样要找得到.
     */
    private static final String BASHRC_PRELUDE = ". $HOME/.bashrc >/dev/null 2>&1 || true";

    private ProcessStopCommandBuilder() {
        // 静态工具类
    }

    // ============== 信号命令 (瞬时, JVM 驱动循环的原子步骤) ==============

    /**
     * TERM 信号命令 — 优雅停止的第一步.
     * {@code kill -TERM [-P] 2>/dev/null || true}: 容错「进程组已空/已死」(v1 勘误 7),
     * EPERM/ESRCH 不误报 — 进程是否真死由等死轮询 + 死后观察裁决.
     */
    public static String buildTermSignalCommand(Integer mainPid, Integer pgid) {
        requirePid(mainPid);
        return signal("kill -TERM", mainPid, pgid) + " 2>/dev/null || true";
    }

    /**
     * KILL 信号命令 — 强制停止 / 优雅宽限到点的升级 / 自定义脚本后的兜底.
     * 一律容错, 进程死没死由观察裁决 (KILL 无法被捕获, 发出即终局).
     */
    public static String buildKillSignalCommand(Integer mainPid, Integer pgid) {
        requirePid(mainPid);
        return signal("kill -KILL", mainPid, pgid) + " 2>/dev/null || true";
    }

    // ============== 自定义 exec_stop 脚本 (heredoc 落地, 不含升级 — 升级在 JVM 侧) ==============

    /**
     * 自定义 exec_stop 命令 (无部署目录 → 不 cd, SSH 默认 cwd).
     *
     * @see #buildCustomStopCommand(String, String, Integer)
     */
    public static String buildCustomStopCommand(String execStop, Integer mainPid) {
        return buildCustomStopCommand(execStop, null, mainPid);
    }

    /**
     * 自定义 exec_stop 命令: 用户脚本 (${MAIN_PID} 字面量替换) heredoc 落地 + 登录 shell 执行.
     * <p>
     * <strong>v4 变化</strong>: 旧版脚本返回后内联「未死升级 KILL」— 升级判断带僵尸守卫,
     * 而 SSH 超时掐断通道会连升级一起丢. v4 脚本命令只负责跑脚本, 升级由 JVM 侧
     * (脚本返回后 {@code isAlive} 判定 + KILL 信号命令) 承担 — 每步独立可观测.
     * 脚本 exit code 不参与决策 (与 v1 语义一致 — 只看 JVM 侧 isAlive 决定升级).
     * <p>
     * cd 部署目录 (2026-09-01 与启动对齐): exec_stop 常用相对路径脚本/相对路径引用;
     * cd 失败不执行脚本 (JVM 侧升级 KILL 兜底). deployPath 已由 CRUD 黑名单校验.
     * <p>
     * 脚本结构: .bashrc source → cd deployPath (判空) → 用户脚本 (2026-11-10 补 cd,
     * 覆盖 .bashrc 里的 cd, 与启动路径 2 的 cwd 契约对齐, 见类注释). deployPath 为空
     * (两参数重载) 不注入脚本内 cd, 保持 SSH 默认 cwd 的既有语义.
     * <p>
     * 无 pgid 参数 (v4): 组信号/单进程信号的决策随升级 KILL 一起上移到 JVM
     * ({@code ProcessStopSupport.upgradeKill} → {@link #buildKillSignalCommand}),
     * 脚本命令本身不发任何信号, pgid 与此路径无关.
     */
    public static String buildCustomStopCommand(String execStop, String deployPath,
                                                Integer mainPid) {
        if (execStop == null || execStop.isBlank()) {
            throw new IllegalArgumentException("execStop 不能为空 (空白应走优雅信号路径)");
        }
        String script = replacePlaceholder(execStop, mainPid);

        String uuid = UUID.randomUUID().toString();
        String tmpFile = "/tmp/sp_stop_" + uuid + ".sh";
        String marker = HEREDOC_MARKER_PREFIX + uuid;

        StringBuilder sb = new StringBuilder();
        // heredoc 用 quoted delimiter ('__STONE_PLUS_DANGER_...__') → 脚本里的 $ ` \ 等不被解释, 完全 verbatim 落盘
        sb.append("cat > ").append(tmpFile).append(" <<'").append(marker).append("'\n");
        // .bashrc 注入首行 (与启动路径 2 对称) — 停止脚本依赖的登录环境变量与 start 同源
        sb.append(BASHRC_PRELUDE).append('\n');
        // 2026-11-10: prelude 之后补 cd deployPath (判空与下方外层 cd 对齐) — ~/.bashrc 里的 cd
        // 会覆盖外层 wrapper 的 cd <deployPath> (启动路径 2 同类问题, 生产实证), 脚本内补 cd
        // 才能覆盖它; || exit 1 → cd 失败脚本退出不执行用户命令, JVM 侧 isAlive → 升级 KILL 兜底
        if (deployPath != null && !deployPath.isBlank()) {
            sb.append("cd ").append(deployPath).append(" || exit 1\n");
        }
        sb.append(script);
        // 脚本可能不以 \n 结尾, 强制 heredoc 闭合前补换行
        if (!script.endsWith("\n")) sb.append('\n');
        sb.append(marker).append('\n');
        sb.append("chmod +x ").append(tmpFile).append('\n');
        // bash -lc: 登录 shell 执行 (读 profile 拿登录环境变量);
        // 执行前先 cd 部署目录 (与启动一致); cd 失败不执行脚本, JVM 侧升级 KILL 兜底
        if (deployPath != null && !deployPath.isBlank()) {
            sb.append("cd ").append(deployPath).append(" && ");
        }
        // 脚本退出后立即 rm -f 清理 (单次 exec 内完成, 不需要 trap)
        sb.append("bash -lc ").append(tmpFile).append("; rm -f ").append(tmpFile);
        return sb.toString();
    }

    // ============== 内部 ==============

    private static void requirePid(Integer mainPid) {
        if (mainPid == null) {
            throw new IllegalArgumentException("mainPid 不能为空 (停止命令必须知道 PID)");
        }
    }

    /** 信号前缀 + 组信号(-P) / 单进程信号(P); PGID==P 才用组信号 (进程组长) */
    private static String signal(String prefix, Integer mainPid, Integer pgid) {
        boolean group = mainPid != null && pgid != null && pgid.intValue() == mainPid.intValue();
        return prefix + (group ? " -" : " ") + mainPid;
    }

    /**
     * 字面量替换 {@code ${MAIN_PID}} → {@code <mainPid>}.
     * mainPid 强制 toString, 不走 String.format / MessageFormat (允许 PID 是负数等极端情况).
     */
    static String replacePlaceholder(String template, Integer mainPid) {
        if (template == null || mainPid == null) return template;
        return template.replace(MAIN_PID_PLACEHOLDER, mainPid.toString());
    }
}
