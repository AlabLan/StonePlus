package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.process.command.ProcessStopCommandBuilder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ProcessStopCommandBuilder} 单测 — v4 信号命令 + 自定义 exec_stop heredoc.
 * <p>
 * v4 (2026-10-26) JVM 驱动化: 旧的优雅/强制 mega chain (TERM + POSIX 等死轮询 +
 * 僵尸守卫 + 升级 KILL 一条字符串) 已拆除 — 等死轮询/升级判定上移 JVM
 * ({@code ProcessStopSupport}, 复用 {@code ProcessHealthChecker.isAlive}),
 * 本类只剩<strong>信号命令</strong>与<strong>自定义脚本落地</strong>两类产物.
 *
 * @author Yanglf
 */
class ProcessStopCommandBuilderTest {

    private static final Integer PID = 12345;

    // ============== 信号命令 (PGID==PID 组信号) ==============

    @Test
    void termSignal_groupLeader_usesGroupSignal() {
        String cmd = ProcessStopCommandBuilder.buildTermSignalCommand(PID, PID);

        assertThat(cmd).isEqualTo("kill -TERM -12345 2>/dev/null || true");
        // v4: 无远端 while 轮询 / 僵尸守卫 / echo 轨迹 (逻辑在 JVM 侧)
        assertThat(cmd).doesNotContain("while ");
        assertThat(cmd).doesNotContain("ps -o stat=");
        assertThat(cmd).doesNotContain("echo ");
    }

    @Test
    void termSignal_notGroupLeader_degradeToSinglePid() {
        // PGID≠PID (纳管已运行入口常见) → 单进程信号, 不误杀同组其它进程
        assertThat(ProcessStopCommandBuilder.buildTermSignalCommand(PID, 9999))
                .isEqualTo("kill -TERM 12345 2>/dev/null || true");
        assertThat(ProcessStopCommandBuilder.buildTermSignalCommand(PID, null))
                .isEqualTo("kill -TERM 12345 2>/dev/null || true");
    }

    @Test
    void termSignal_throwsWhen_pidIsNull() {
        assertThatThrownBy(() -> ProcessStopCommandBuilder.buildTermSignalCommand(null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mainPid");
        assertThatThrownBy(() -> ProcessStopCommandBuilder.buildKillSignalCommand(null, PID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mainPid");
    }

    // ============== KILL 信号命令 ==============

    @Test
    void killSignal_groupLeader_usesGroupKillWithTolerance() {
        // || true 容错 (v1 勘误 7): 进程组已空不报 exit 1
        assertThat(ProcessStopCommandBuilder.buildKillSignalCommand(PID, PID))
                .isEqualTo("kill -KILL -12345 2>/dev/null || true");
    }

    @Test
    void killSignal_notGroupLeader_singlePidKill() {
        assertThat(ProcessStopCommandBuilder.buildKillSignalCommand(PID, 9999))
                .isEqualTo("kill -KILL 12345 2>/dev/null || true");
    }

    @Test
    void signalCommands_noLoginShellWrapper() {
        // 信号命令无环境依赖 (kill 是内建/标准命令), 不套 bash -lc — 保持命令最短
        assertThat(ProcessStopCommandBuilder.buildTermSignalCommand(PID, PID)).doesNotContain("bash -lc");
        assertThat(ProcessStopCommandBuilder.buildKillSignalCommand(PID, PID)).doesNotContain("bash -lc");
        // 信号命令不注入 .bashrc (与自定义脚本对称性只在脚本侧)
        assertThat(ProcessStopCommandBuilder.buildTermSignalCommand(PID, PID)).doesNotContain(". $HOME/.bashrc");
    }

    // ============== 自定义 exec_stop 脚本 + ${MAIN_PID} 替换 ==============

    @Test
    void customStop_withMainPidPlaceholder_replaced() {
        // v4: 自定义脚本只负责跑脚本 — 升级 KILL 由 JVM 侧承担, 不再内联升级链
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "kill -TERM ${MAIN_PID}", PID);

        assertThat(cmd).startsWith("cat > /tmp/sp_stop_");          // heredoc 落地
        assertThat(cmd).contains("bash -lc /tmp/sp_stop_");         // 登录 shell 执行
        assertThat(cmd).contains("rm -f /tmp/sp_stop_");            // 链尾清理
        assertThat(cmd).contains("kill -TERM 12345");               // ${MAIN_PID} 已替换进脚本
        assertThat(cmd).doesNotContain("${MAIN_PID}");
        // v4 红线: 脚本命令不含升级 KILL / echo 轨迹 (升级在 ProcessStopSupport JVM 侧)
        assertThat(cmd).doesNotContain("kill -KILL");
        assertThat(cmd).doesNotContain("if kill -0");
        assertThat(cmd).doesNotContain("echo upgrade");
        assertThat(cmd).doesNotContain("echo done");
    }

    @Test
    void customStop_blank_execStop_throws() {
        // v4: 空白 exec_stop 应走优雅信号路径 (Support 分流), builder 直接拒绝
        assertThatThrownBy(() -> ProcessStopCommandBuilder.buildCustomStopCommand("   ", PID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("execStop");
        assertThatThrownBy(() -> ProcessStopCommandBuilder.buildCustomStopCommand(null, PID))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customStop_tomcatShutdownScript() {
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "/opt/tomcat/bin/shutdown.sh", PID);
        assertThat(cmd).startsWith("cat > /tmp/sp_stop_");          // heredoc 落地
        assertThat(cmd).contains("/opt/tomcat/bin/shutdown.sh");    // 脚本原样落盘
        assertThat(cmd).contains("bash -lc /tmp/sp_stop_");
    }

    @Test
    void customStop_multiplePlaceholders_allReplaced() {
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "echo PID=${MAIN_PID} && kill ${MAIN_PID}", PID);
        assertThat(cmd).contains("echo PID=12345 && kill 12345");
        assertThat(cmd).doesNotContain("${MAIN_PID}");
    }

    @Test
    void customStop_placeholderNoMatch_keptLiteral() {
        // 占位符不存在 → 原样保留 (不强求 exec_stop 必须含占位符)
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand("kill 9999", PID);
        assertThat(cmd).contains("kill 9999");
    }

    @Test
    void customStop_scriptWithSingleQuotes_heredocKeepsVerbatim() {
        // 脚本含单引号 → 不能单引号包裹, heredoc quoted delimiter 原样落盘 (登录 shell 改造的动机之一)
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "echo 'shutdown' && kill ${MAIN_PID}", PID);
        assertThat(cmd).contains("echo 'shutdown' && kill 12345");
        assertThat(cmd).doesNotContain("${MAIN_PID}");
        assertThat(cmd).startsWith("cat > /tmp/sp_stop_");
    }

    @Test
    void customStop_withDeployPath_cdBeforeExec() {
        // 与启动 cd 语义对齐: heredoc 落地后先 cd 部署目录再 bash -lc (支持相对路径脚本/相对引用)
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "./bin/stop.sh ${MAIN_PID}", "/opt/myapp", PID);
        assertThat(cmd).startsWith("cat > /tmp/sp_stop_");
        assertThat(cmd).contains("cd /opt/myapp && bash -lc /tmp/sp_stop_");
        assertThat(cmd).contains("./bin/stop.sh 12345");   // ${MAIN_PID} 替换 + 相对路径脚本原样
        assertThat(cmd).contains("rm -f /tmp/sp_stop_");
    }

    @Test
    void customStop_bashrcPrelude_injectedAsScriptFirstLine() {
        // 2026-09-10: 与启动 .bashrc 注入对称 — 停止脚本依赖的登录环境变量与 start 同源
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "kill -TERM ${MAIN_PID}", PID);

        // prelude 在 heredoc 内容里 (cat 之后、用户脚本之前), 只注入一次
        assertThat(cmd).contains(". $HOME/.bashrc >/dev/null 2>&1 || true");
        assertThat(cmd.indexOf(". $HOME/.bashrc >/dev/null 2>&1 || true"))
                .isEqualTo(cmd.lastIndexOf(". $HOME/.bashrc >/dev/null 2>&1 || true"));
        int catIdx = cmd.indexOf("cat > /tmp/sp_stop_");
        int preludeIdx = cmd.indexOf(". $HOME/.bashrc");
        int userCmdIdx = cmd.indexOf("kill -TERM 12345");
        assertThat(preludeIdx).isGreaterThan(catIdx);
        assertThat(preludeIdx).isLessThan(userCmdIdx);
    }

    @Test
    void customStop_scriptCd_afterPrelude_beforeScript() {
        // 2026-11-10 修复 (与启动路径 2 同步): 脚本内 prelude 之后补 cd deployPath || exit 1 —
        // ~/.bashrc 里的 cd 会覆盖外层 wrapper 的 cd, prelude 之后在脚本内补 cd 才能覆盖它;
        // || exit 1 → cd 失败脚本退出不执行用户命令, JVM 侧 isAlive → 升级 KILL 兜底
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "kill -TERM ${MAIN_PID}", "/opt/myapp", PID);

        String cdLine = "cd /opt/myapp || exit 1";
        int catIdx = cmd.indexOf("cat > /tmp/sp_stop_");
        int preludeIdx = cmd.indexOf(". $HOME/.bashrc");
        int cdIdx = cmd.indexOf(cdLine);
        int userCmdIdx = cmd.indexOf("kill -TERM 12345");
        // cd 行在 heredoc 脚本内容里, 顺序: cat → prelude → cd → 用户脚本
        assertThat(cdIdx).isPositive();
        assertThat(cdIdx).isGreaterThan(catIdx);
        assertThat(cdIdx).isGreaterThan(preludeIdx);
        assertThat(cdIdx).isLessThan(userCmdIdx);
        // 完整 cd 行 (带 || exit 1) 恰好一次 — 外层 wrapper 的 cd /opt/myapp 不带 || exit 1, 不混淆
        assertThat(cmd.indexOf(cdLine)).isEqualTo(cmd.lastIndexOf(cdLine));
    }

    @Test
    void customStop_deployPathNull_skipsCd() {
        // deployPath 为空 (未知部署目录) → 跳过 cd, 保持旧行为
        String cmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                "kill ${MAIN_PID}", null, PID);
        assertThat(cmd).contains("bash -lc /tmp/sp_stop_");
        assertThat(cmd).doesNotContain("cd ");
    }

    // ============== 僵尸守卫语义迁移 (2026-09-04 守卫 → v4 JVM 侧 isAlive) ==============

    @Test
    void v4_noShellSideZombieGuardRemains() {
        // 旧守卫 `! ps | grep ^Z` 已随 mega chain 删除 — 僵尸判定由
        // ProcessHealthChecker.isAlive (JVM 侧) 单份承担, 本类不再出现
        assertThat(ProcessStopCommandBuilder.buildTermSignalCommand(PID, PID)).doesNotContain("ps -o stat=");
        assertThat(ProcessStopCommandBuilder.buildKillSignalCommand(PID, PID)).doesNotContain("ps -o stat=");
        String custom = ProcessStopCommandBuilder.buildCustomStopCommand("kill ${MAIN_PID}", PID);
        assertThat(custom).doesNotContain("ps -o stat=");
    }
}
