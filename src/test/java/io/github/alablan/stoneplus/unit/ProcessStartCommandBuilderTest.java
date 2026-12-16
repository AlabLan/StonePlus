package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.process.command.ProcessStartCommandBuilder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ProcessStartCommandBuilder} 单测 — SPEC §6.1 L507 要求的 6 case.
 *
 * @author Yanglf
 */
class ProcessStartCommandBuilderTest {

    private static final String DEPLOY_PATH = "/opt/myapp";

    // ============== 路径 1: 单行无元字符 ==============

    @Test
    void path1_singleLineNoMetachar() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, "java -jar myapp.jar");

        // 外层套 bash -lc (非交互登录 shell) → exec_start 可直接依赖登录环境变量 (JAVA_HOME 等);
        // 2026-09-10 起外层 wrapper 首部注入 .bashrc source (鲁棒性)
        assertThat(cmd).isEqualTo(
                "bash -lc '. $HOME/.bashrc >/dev/null 2>&1 || true; cd /opt/myapp"
                        + " && ( setsid java -jar myapp.jar > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'");
        // 路径 1 不应出现 heredoc marker
        assertThat(cmd).doesNotContain("__STONE_PLUS_DANGER_DO_NOT_USE_");
        // 不应出现 trap 清理 (仅路径 2 需要) / /tmp 落地
        assertThat(cmd).doesNotContain("trap");
        assertThat(cmd).doesNotContain("cat >");
    }

    @Test
    void path1_bashScriptWithAbsolutePath() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "bash /opt/myapp/start.sh");

        assertThat(cmd).isEqualTo(
                "bash -lc '. $HOME/.bashrc >/dev/null 2>&1 || true; cd /opt/myapp"
                        + " && ( setsid bash /opt/myapp/start.sh > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'");
        assertThat(cmd).doesNotContain("cat >");
    }

    @Test
    void path1_redisServerWithFlags() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand("/etc/redis",
                "redis-server --port 6379 --daemonize yes");

        assertThat(cmd).startsWith("bash -lc '. $HOME/.bashrc >/dev/null 2>&1 || true; cd /etc/redis && ( setsid redis-server");
        assertThat(cmd).endsWith("> /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'");
    }

    // ============== 调试启动模式 (2026-09-10) ==============

    @Test
    void path1_debugStart_redirectsToDeployLog() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "java -jar myapp.jar", true);

        // stdout/stderr 重定向到部署目录调试日志 (覆盖写), 替代 /dev/null
        assertThat(cmd).contains("( setsid java -jar myapp.jar"
                + " > /opt/myapp/.stoneplus-debug-start.log 2>&1 < /dev/null & exit 0 )");
        assertThat(cmd).doesNotContain("> /dev/null 2>&1");
        assertThat(cmd).contains(". $HOME/.bashrc >/dev/null 2>&1 || true");
        // 正常模式不受影响
        String normal = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, "java -jar myapp.jar");
        assertThat(normal).contains("> /dev/null 2>&1");
        assertThat(normal).doesNotContain("stoneplus-debug-start.log");
    }

    @Test
    void path2_debugStart_redirectsToDeployLog() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo 'hello' | grep hello", true);

        assertThat(cmd).contains("( setsid bash -lc /tmp/sp_");
        // stdout/stderr 重定向到部署目录调试日志 (覆盖写), 替代 /dev/null
        assertThat(cmd).contains("> /opt/myapp/.stoneplus-debug-start.log 2>&1 < /dev/null & exit 0 )");
        assertThat(cmd).doesNotContain("> /dev/null 2>&1");
    }

    @Test
    void debugLogPath_deployPathWithTrailingSlash_noDoubleSlash() {
        // 2026-09-10 真实执行记录实证: deployPath 尾部带斜杠 → 拼接出 "//" 双斜杠, 统一剥全部尾部斜杠
        assertThat(ProcessStartCommandBuilder.debugLogPath("/opt/myapp/node_exporter/"))
                .isEqualTo("/opt/myapp/node_exporter/.stoneplus-debug-start.log");
        assertThat(ProcessStartCommandBuilder.debugLogPath("/opt/myapp"))
                .isEqualTo("/opt/myapp/.stoneplus-debug-start.log");
        assertThat(ProcessStartCommandBuilder.debugLogPath("/opt/myapp//"))
                .isEqualTo("/opt/myapp/.stoneplus-debug-start.log");
        assertThat(ProcessStartCommandBuilder.debugLogPath("/opt/myapp///"))
                .isEqualTo("/opt/myapp/.stoneplus-debug-start.log");
        // 边界: 根目录 → "/.stoneplus-debug-start.log" (语义正确)
        assertThat(ProcessStartCommandBuilder.debugLogPath("/"))
                .isEqualTo("/.stoneplus-debug-start.log");
    }

    // ============== 路径 2: 多行 / 含 shell 元字符 ==============

    @Test
    void path2_containsPipe() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo 'hello' | grep hello");

        assertThat(cmd).contains("cat > /tmp/sp_");
        assertThat(cmd).contains(".sh <<'__STONE_PLUS_DANGER_DO_NOT_USE_");
        assertThat(cmd).contains("echo 'hello' | grep hello");
        assertThat(cmd).contains("chmod +x /tmp/sp_");
        // 2026-09-10 竞态修复: 自删取代外层 trap EXIT (外层 rm 与内层 bash 打开文件竞争,
        // 真实主机实证内层 "No such file or directory")
        assertThat(cmd).contains("rm -f -- \"$0\"");
        assertThat(cmd).doesNotContain("trap");
        // 最终执行: cd && ( setsid bash -lc /tmp/sp_<uuid>.sh > /dev/null ... & exit 0 ) — 登录 shell 执行脚本
        assertThat(cmd).contains("( setsid bash -lc /tmp/sp_");
        assertThat(cmd).endsWith("> /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED");
    }

    @Test
    void path2_selfDelete_isFirstScriptLine_beforeBashrcPrelude() {
        // 自删必须是脚本第一行 (fd 已打开, unlink 后续照常读), 且先于 .bashrc prelude —
        // 即便 .bashrc 异常/挂起, /tmp 清理也已发生
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo 'hello' | grep hello");

        int catIdx = cmd.indexOf("cat > /tmp/sp_");
        int rmIdx = cmd.indexOf("rm -f -- \"$0\"");
        int preludeIdx = cmd.indexOf(BASHRC_PRELUDE_SENTINEL);
        int userCmdIdx = cmd.indexOf("echo 'hello'");
        assertThat(rmIdx).isGreaterThan(catIdx);
        assertThat(rmIdx).isLessThan(preludeIdx);
        assertThat(preludeIdx).isLessThan(userCmdIdx);
        // 外层不再有 trap / 任何对 tmpFile 的 rm (清理责任完全在脚本内部)
        assertThat(cmd).doesNotContain("trap");
        int chmodIdx = cmd.indexOf("\nchmod +x /tmp/sp_");
        String outerPart = cmd.substring(chmodIdx);
        assertThat(outerPart).doesNotContain("rm -f");
    }

    @Test
    void path2_bashrcPrelude_injectedAsScriptFirstLine() {
        // 2026-09-10: 路径 2 的 .bashrc source 注入在 heredoc 脚本首行 (非 wrapper) —
        // 内层 bash cmdline 保持只有 /tmp 路径, 特征匹配零污染
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo 'hello' | grep hello");

        // prelude 出现在 heredoc 内容里 (cat 之后、marker 之前)
        int catIdx = cmd.indexOf("cat > /tmp/sp_");
        int preludeIdx = cmd.indexOf(". $HOME/.bashrc >/dev/null 2>&1 || true");
        int userCmdIdx = cmd.indexOf("echo 'hello'");
        assertThat(preludeIdx).isPositive();
        assertThat(preludeIdx).isGreaterThan(catIdx);
        assertThat(preludeIdx).isLessThan(userCmdIdx);
        // prelude 只注入一次 (脚本内), wrapper 上没有
        assertThat(cmd.indexOf(BASHRC_PRELUDE_SENTINEL))
                .isEqualTo(cmd.lastIndexOf(BASHRC_PRELUDE_SENTINEL));
    }

    private static final String BASHRC_PRELUDE_SENTINEL = ". $HOME/.bashrc >/dev/null 2>&1 || true";

    @Test
    void path2_scriptCd_afterPrelude_beforeUserCmd() {
        // 2026-11-10 修复: 脚本内 prelude 之后补 cd deployPath || exit 1 —
        // 远端 ~/.bashrc 里的 cd 会覆盖外层 wrapper 的 cd <deployPath> (新疆集群
        // START_NO_MATCH_TIMEOUT 实证), 唯有 prelude 之后在脚本内补 cd 才能覆盖它;
        // || exit 1 保证 cd 失败不执行用户命令 (错误 cwd 下执行比失败更难排查)
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo 'hello' | grep hello");

        String cdLine = "cd /opt/myapp || exit 1";
        int catIdx = cmd.indexOf("cat > /tmp/sp_");
        int preludeIdx = cmd.indexOf(BASHRC_PRELUDE_SENTINEL);
        int cdIdx = cmd.indexOf(cdLine);
        int userCmdIdx = cmd.indexOf("echo 'hello'");
        int markerIdx = cmd.indexOf("\n__STONE_PLUS_DANGER_DO_NOT_USE_");
        // cd 行在 heredoc 脚本内容里, 顺序: cat → rm → prelude → cd → 用户命令 → 闭合 marker
        assertThat(cdIdx).isPositive();
        assertThat(cdIdx).isGreaterThan(catIdx);
        assertThat(cdIdx).isGreaterThan(preludeIdx);
        assertThat(cdIdx).isLessThan(userCmdIdx);
        assertThat(cdIdx).isLessThan(markerIdx);
        // 完整 cd 行 (带 || exit 1) 恰好一次 — 外层 wrapper 的 cd /opt/myapp 不带 || exit 1, 不混淆
        assertThat(cmd.indexOf(cdLine)).isEqualTo(cmd.lastIndexOf(cdLine));
    }

    @Test
    void path2_multiLine() {
        // 多行 heredoc 内容
        String execStart = "#!/bin/bash\nexport JAVA_HOME=/opt/jdk\njava -jar /opt/myapp/myapp.jar";
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, execStart);

        // heredoc marker 必须包含完整 exec_start (verbatim)
        assertThat(cmd).contains("#!/bin/bash");
        assertThat(cmd).contains("export JAVA_HOME=/opt/jdk");
        assertThat(cmd).contains("java -jar /opt/myapp/myapp.jar");
        // execStart 不以 \n 结尾时, builder 自动补 \n 再闭合 marker (保证 heredoc 闭合正确)
        assertThat(cmd).contains("__STONE_PLUS_DANGER_DO_NOT_USE_");
    }

    @Test
    void path2_containsSingleQuote() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "bash /opt/myapp/start.sh --arg='value with spaces'");

        // 单引号走路径 2 (因为 exec_start 含 ')')
        assertThat(cmd).contains("cat > /tmp/sp_");
        // heredoc 用 quoted delimiter, 脚本里的单引号 verbatim 落盘
        assertThat(cmd).contains("bash /opt/myapp/start.sh --arg='value with spaces'");
    }

    @Test
    void path2_containsBacktick() {
        // 反引号 (命令替换) → 路径 2
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo `hostname`");

        assertThat(cmd).contains("cat > /tmp/sp_");
        assertThat(cmd).contains("echo `hostname`");
    }

    @Test
    void path2_containsDollar() {
        String cmd = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH,
                "echo $JAVA_HOME");

        assertThat(cmd).contains("cat > /tmp/sp_");
        // heredoc quoted delimiter 防止 $JAVA_HOME 被 shell 解释
        assertThat(cmd).contains("echo $JAVA_HOME");
    }

    // ============== 校验 ==============

    @Test
    void empty_execStart_throws() {
        assertThatThrownBy(() -> ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("execStart");
    }

    @Test
    void blank_execStart_throws() {
        assertThatThrownBy(() -> ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void null_execStart_throws() {
        assertThatThrownBy(() -> ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void empty_deployPath_throws() {
        assertThatThrownBy(() -> ProcessStartCommandBuilder.buildStartCommand("", "java -jar x.jar"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("deployPath");
    }

    // ============== UUID marker 唯一性 ==============

    @Test
    void each_invocation_generates_uniqueTmpFile() {
        String cmd1 = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, "echo hi | grep hi");
        String cmd2 = ProcessStartCommandBuilder.buildStartCommand(DEPLOY_PATH, "echo hi | grep hi");

        // 同一命令两次调用, marker 不同 (UUID)
        assertThat(cmd1).isNotEqualTo(cmd2);
        // 都包含 /tmp/sp_ 前缀
        assertThat(cmd1).contains("/tmp/sp_");
        assertThat(cmd2).contains("/tmp/sp_");
    }
}