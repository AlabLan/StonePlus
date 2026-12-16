package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdCommands;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SystemdCommands} 单元测试.
 * <p>
 * systemctl 命令构建 + {@code systemctl show} 输出解析, 覆盖矩阵:
 * <ul>
 *   <li>命令构建: show 永远无 sudo; start/stop/restart 按 ROOT / SUDO_NOPASS / SUDO_PASS 三型</li>
 *   <li>parseShowOutput: 正常输出 / Description 含 '=' / MainPID=0 → null / not-found 输出 / 空输入</li>
 *   <li>mapState 五分支 + 未知值 → UNKNOWN</li>
 *   <li>isUnitUnmanageable: not-found / masked (LoadState 或 UnitFileState)</li>
 *   <li>isSudoAuthFailure / isValidUnitName 注入防御</li>
 * </ul>
 * <p>
 * 这是 contract — 解析/构建行为改变需同步更新本测试.
 *
 * @author Yanglf
 */
class SystemdCommandsTest {

    // ============== 命令构建: show ==============

    @Test
    @DisplayName("buildShowCommand: 探测命令永远无 sudo (show 无需特权, NORMAL 可执行)")
    void buildShowCommand_noSudo() {
        String cmd = SystemdCommands.buildShowCommand("nginx.service");

        assertThat(cmd).isEqualTo("systemctl show nginx.service -p " + SystemdCommands.SHOW_PROPERTIES);
        assertThat(cmd).doesNotContain("sudo");
    }

    // ============== 命令构建: 变更操作三型 ==============

    @Nested
    @DisplayName("buildActionCommand: 按账号类型构建")
    class ActionCommands {

        @Test
        @DisplayName("ROOT → 直接执行, 无前缀")
        void root_noPrefix() {
            assertThat(SystemdCommands.buildActionCommand("start", "nginx.service", true, false))
                    .isEqualTo("systemctl start nginx.service");
        }

        @Test
        @DisplayName("SUDO_NOPASS → LC_ALL=C sudo 前缀 (锁 sudo 自身消息), 无 -S")
        void sudoNopass_plainSudo() {
            assertThat(SystemdCommands.buildActionCommand("stop", "nginx.service", false, false))
                    .isEqualTo("LC_ALL=C sudo systemctl stop nginx.service");
        }

        @Test
        @DisplayName("SUDO_PASS → LC_ALL=C sudo -S 前缀 (密码走 exec stdin)")
        void sudoPass_sudoDashS() {
            assertThat(SystemdCommands.buildActionCommand("restart", "nginx.service", false, true))
                    .isEqualTo("LC_ALL=C sudo -S systemctl restart nginx.service");
        }

        @ParameterizedTest
        @CsvSource({"start", "stop", "restart"})
        @DisplayName("三种 action 均按同一模式构建")
        void allActions_sameShape(String action) {
            assertThat(SystemdCommands.buildActionCommand(action, "redis.service", false, false))
                    .isEqualTo("LC_ALL=C sudo systemctl " + action + " redis.service");
        }
    }

    // ============== parseShowOutput ==============

    @Nested
    @DisplayName("parseShowOutput: key=value 解析")
    class ParseShowOutput {

        @Test
        @DisplayName("正常 running 服务输出 → 全字段解析, MainPID 有效值")
        void parseRunningUnit() {
            String stdout = """
                    LoadState=loaded
                    ActiveState=active
                    SubState=running
                    MainPID=1234
                    UnitFileState=enabled
                    Description=The nginx HTTP and reverse proxy server
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.loadState()).isEqualTo("loaded");
            assertThat(s.activeState()).isEqualTo("active");
            assertThat(s.subState()).isEqualTo("running");
            assertThat(s.unitFileState()).isEqualTo("enabled");
            assertThat(s.mainPid()).isEqualTo(1234);
            assertThat(s.description()).isEqualTo("The nginx HTTP and reverse proxy server");
        }

        @Test
        @DisplayName("Description 含 '=' → 按首个 '=' 切分, 值保留后续 '='")
        void parseDescriptionContainingEquals() {
            String stdout = """
                    LoadState=loaded
                    ActiveState=active
                    SubState=running
                    MainPID=42
                    UnitFileState=enabled
                    Description=env: KEY=value parser demo
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.description()).isEqualTo("env: KEY=value parser demo");
            assertThat(s.activeState()).isEqualTo("active");
        }

        @Test
        @DisplayName("MainPID=0 (无主进程, e.g. inactive 服务) → mainPid=null")
        void parseMainPidZero_returnsNull() {
            String stdout = """
                    LoadState=loaded
                    ActiveState=inactive
                    SubState=dead
                    MainPID=0
                    UnitFileState=disabled
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.mainPid()).isNull();
            assertThat(s.activeState()).isEqualTo("inactive");
            assertThat(s.subState()).isEqualTo("dead");
        }

        @Test
        @DisplayName("LoadState=not-found (unit 不存在) → 照常解析, exit 0 场景")
        void parseNotFoundUnit() {
            // systemctl show 对不存在的 unit 仍 exit 0, ActiveState=inactive
            String stdout = """
                    LoadState=not-found
                    ActiveState=inactive
                    SubState=dead
                    UnitFileState=
                    Description=
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.loadState()).isEqualTo("not-found");
            assertThat(s.activeState()).isEqualTo("inactive");
            // 空值归一为 null
            assertThat(s.unitFileState()).isNull();
            assertThat(s.description()).isNull();
            assertThat(s.mainPid()).isNull();
        }

        @Test
        @DisplayName("masked 服务输出 → loadState=masked 原样落库")
        void parseMaskedUnit() {
            String stdout = """
                    LoadState=masked
                    ActiveState=inactive
                    SubState=dead
                    UnitFileState=masked
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.loadState()).isEqualTo("masked");
            assertThat(s.unitFileState()).isEqualTo("masked");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("stdout 为 null / 空 → 全 null 快照 (不抛异常)")
        void parseEmptyOutput_allNull(String stdout) {
            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.loadState()).isNull();
            assertThat(s.activeState()).isNull();
            assertThat(s.subState()).isNull();
            assertThat(s.unitFileState()).isNull();
            assertThat(s.mainPid()).isNull();
            assertThat(s.description()).isNull();
        }

        @Test
        @DisplayName("防御: 空行 / 无 '=' 行 / 未知 key 均被忽略")
        void parseIgnoresGarbageLines() {
            String stdout = """

                    this line has no equals sign
                    UnknownProp=whatever
                    ActiveState=active
                    =orphanvalue
                    """;

            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput(stdout);

            assertThat(s.activeState()).isEqualTo("active");
            assertThat(s.loadState()).isNull();
        }

        @Test
        @DisplayName("MainPID 非数字 → mainPid=null (不抛异常)")
        void parseInvalidMainPid_returnsNull() {
            SystemdUnitSnapshot s = SystemdCommands.parseShowOutput("MainPID=abc\n");

            assertThat(s.mainPid()).isNull();
        }
    }

    // ============== mapState ==============

    @Nested
    @DisplayName("mapState: (LoadState, ActiveState) → 业务态")
    class MapState {

        @ParameterizedTest
        @CsvSource({
                "loaded, active,       RUNNING",
                "loaded, inactive,     STOPPED",
                "loaded, failed,       FAILED",
                "loaded, activating,   TRANSIENT",
                "loaded, deactivating, TRANSIENT",
                "loaded, reloading,    TRANSIENT"
        })
        @DisplayName("LoadState 正常时按 ActiveState 映射")
        void knownStates(String loadState, String activeState, SystemdServiceState expected) {
            assertThat(SystemdCommands.mapState(loadState, activeState)).isEqualTo(expected);
        }

        @Test
        @DisplayName("回归: unit 被删 (not-found + inactive) → UNTRACKED, 绝不能是 STOPPED")
        void deletedUnit_untrackedNotStopped() {
            // systemctl show 对不存在的 unit 仍 exit 0 且 ActiveState=inactive,
            // 早期版本只看 ActiveState → 误判成 STOPPED, 用户以为"服务停了"实为"服务没了"
            assertThat(SystemdCommands.mapState("not-found", "inactive"))
                    .isEqualTo(SystemdServiceState.UNTRACKED);
        }

        @ParameterizedTest
        @CsvSource({
                "masked,    inactive",
                "not-found, active",
                "NOT-FOUND, inactive"
        })
        @DisplayName("LoadState ∈ {not-found, masked} 优先短路 → UNTRACKED (即使 ActiveState=active)")
        void unmanageableLoadState_shortCircuits(String loadState, String activeState) {
            assertThat(SystemdCommands.mapState(loadState, activeState))
                    .isEqualTo(SystemdServiceState.UNTRACKED);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"weird-state", "maintenance"})
        @DisplayName("LoadState 为 null 且 ActiveState 未知 → UNKNOWN")
        void unknownStates(String activeState) {
            // 空字符串走 default 分支 (不在已知 case 内) → UNKNOWN
            assertThat(SystemdCommands.mapState(null, activeState))
                    .isEqualTo(SystemdServiceState.UNKNOWN);
        }

        @Test
        @DisplayName("LoadState 为 null (从未探测) → 不短路, 按 ActiveState 正常映射")
        void nullLoadState_fallsThrough() {
            assertThat(SystemdCommands.mapState(null, "active"))
                    .isEqualTo(SystemdServiceState.RUNNING);
        }

        @Test
        @DisplayName("大小写不敏感: LOADED + ACTIVE → RUNNING")
        void caseInsensitive() {
            assertThat(SystemdCommands.mapState("LOADED", "ACTIVE"))
                    .isEqualTo(SystemdServiceState.RUNNING);
        }

        @Test
        @DisplayName("activating + SubState=auto-restart → AUTO_RESTARTING (自动重启循环, 非普通启动中)")
        void autoRestart_loop_recognized() {
            // Restart=always 且进程反复崩溃: ActiveState=activating + SubState=auto-restart
            // 若并入 TRANSIENT 用户会一直等"收敛"但永不收敛 → 独立成态
            assertThat(SystemdCommands.mapState("loaded", "activating", "auto-restart"))
                    .isEqualTo(SystemdServiceState.AUTO_RESTARTING);
        }

        @Test
        @DisplayName("activating + SubState=running 等非 auto-restart → 仍 TRANSIENT (普通启动中)")
        void autoRestart_otherSubState_stillTransient() {
            assertThat(SystemdCommands.mapState("loaded", "activating", "start-post"))
                    .isEqualTo(SystemdServiceState.TRANSIENT);
            assertThat(SystemdCommands.mapState("loaded", "activating", "running"))
                    .isEqualTo(SystemdServiceState.TRANSIENT);
        }

        @Test
        @DisplayName("二参 mapState (subState=null) 兼容: activating → TRANSIENT")
        void twoArg_activating_transient() {
            assertThat(SystemdCommands.mapState("loaded", "activating"))
                    .isEqualTo(SystemdServiceState.TRANSIENT);
        }
    }

    // ============== parseListUnits / parseListUnitFiles (unit 发现) ==============

    @Nested
    @DisplayName("parseListUnits: UNIT LOAD ACTIVE SUB DESCRIPTION 解析")
    class ParseListUnits {

        private static final String TYPICAL_OUTPUT = """
                nginx.service                      loaded    active   running The nginx HTTP and reverse proxy server
                redis.service                      loaded    inactive dead     Advanced key-value store
                systemd-journald.service           loaded    active   running Journal Service
                getty@tty1.service                 loaded    active   running Getty on tty1
                """;

        @Test
        @DisplayName("正常输出: 列数、状态、DESCRIPTION 内含空格均保留")
        void parseTypicalOutput() {
            Map<String, SystemdUnitEntry> units = SystemdCommands.parseListUnits(TYPICAL_OUTPUT);

            assertThat(units).hasSize(4);
            SystemdUnitEntry nginx = units.get("nginx.service");
            assertThat(nginx.loadState()).isEqualTo("loaded");
            assertThat(nginx.activeState()).isEqualTo("active");
            assertThat(nginx.subState()).isEqualTo("running");
            assertThat(nginx.description()).isEqualTo("The nginx HTTP and reverse proxy server");
            // 模板实例 (含 @) 也要能解析
            assertThat(units).containsKey("getty@tty1.service");
        }

        @Test
        @DisplayName("无 DESCRIPTION 列 (只有 4 列) → description=null, 其余正常")
        void parseWithoutDescription() {
            Map<String, SystemdUnitEntry> units =
                    SystemdCommands.parseListUnits("redis.service loaded inactive dead\n");

            SystemdUnitEntry redis = units.get("redis.service");
            assertThat(redis.description()).isNull();
            assertThat(redis.subState()).isEqualTo("dead");
            // list-units 本身不带 UnitFileState, 由 list-unit-files 补
            assertThat(redis.unitFileState()).isNull();
        }

        @Test
        @DisplayName("防御: 空行 / 字段数不足 / 非法 unit 名 均跳过, 不抛异常")
        void parseSkipsGarbage() {
            String stdout = """
                    nginx.service loaded active running OK

                    too-few-columns
                    bad;rm -rf.service loaded active running injection attempt
                    -leading-dash.service loaded active running nope
                    """;

            Map<String, SystemdUnitEntry> units = SystemdCommands.parseListUnits(stdout);

            assertThat(units).containsOnlyKeys("nginx.service");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("stdout 为 null / 空 → 空 map")
        void parseEmpty(String stdout) {
            assertThat(SystemdCommands.parseListUnits(stdout)).isEmpty();
        }
    }

    @Nested
    @DisplayName("parseListUnitFiles: UNIT FILE STATE 解析")
    class ParseListUnitFiles {

        @Test
        @DisplayName("正常输出 → unit 名 → UnitFileState 映射 (含 masked)")
        void parseTypicalOutput() {
            String stdout = """
                    nginx.service                     enabled
                    redis.service                     disabled
                    evil.service                      masked
                    dbus.service                      static
                    """;

            Map<String, String> states = SystemdCommands.parseListUnitFiles(stdout);

            assertThat(states)
                    .containsEntry("nginx.service", "enabled")
                    .containsEntry("redis.service", "disabled")
                    .containsEntry("evil.service", "masked")
                    .containsEntry("dbus.service", "static");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("stdout 为 null / 空 → 空 map")
        void parseEmpty(String stdout) {
            assertThat(SystemdCommands.parseListUnitFiles(stdout)).isEmpty();
        }
    }

    // ============== isUnitUnmanageable ==============

    @Nested
    @DisplayName("isUnitUnmanageable: 提交门禁判定")
    class Unmanageable {

        @Test
        @DisplayName("LoadState=not-found → 不可管理")
        void notFound() {
            SystemdUnitSnapshot s = new SystemdUnitSnapshot(
                    "not-found", "inactive", "dead", null, null, null);
            assertThat(SystemdCommands.isUnitUnmanageable(s)).isTrue();
        }

        @Test
        @DisplayName("LoadState=masked → 不可管理")
        void maskedLoadState() {
            SystemdUnitSnapshot s = new SystemdUnitSnapshot(
                    "masked", "inactive", "dead", "masked", null, null);
            assertThat(SystemdCommands.isUnitUnmanageable(s)).isTrue();
        }

        @Test
        @DisplayName("UnitFileState=masked (LoadState 正常) → 不可管理")
        void maskedUnitFileState() {
            SystemdUnitSnapshot s = new SystemdUnitSnapshot(
                    "loaded", "inactive", "dead", "masked", null, null);
            assertThat(SystemdCommands.isUnitUnmanageable(s)).isTrue();
        }

        @Test
        @DisplayName("loaded + enabled → 可管理")
        void loadedEnabled_manageable() {
            SystemdUnitSnapshot s = new SystemdUnitSnapshot(
                    "loaded", "active", "running", "enabled", 123, "demo");
            assertThat(SystemdCommands.isUnitUnmanageable(s)).isFalse();
        }

        @Test
        @DisplayName("null 快照 → 不拦截 (无探测数据时不预断)")
        void nullSnapshot_manageable() {
            assertThat(SystemdCommands.isUnitUnmanageable(null)).isFalse();
        }
    }

    // ============== isSudoAuthFailure (判定已收口到 RemoteFailureKeywords) ==============

    @Nested
    @DisplayName("isSudoAuthFailure: stderr 判定 (共用实现, 原 SystemdCommands 内一份已删)")
    class SudoAuthFailure {

        @ParameterizedTest
        @ValueSource(strings = {
                "sudo: 3 incorrect password attempts",
                "[sudo] password for ops: Sorry, try again.",
                "SUDO: INCORRECT PASSWORD"   // 大小写不敏感
        })
        @DisplayName("命中关键词 → true")
        void matchesKeywords(String stderr) {
            assertThat(RemoteFailureKeywords.isSudoAuthFailure(stderr)).isTrue();
        }

        @Test
        @DisplayName("stderr 为 null → false")
        void nullStderr_false() {
            assertThat(RemoteFailureKeywords.isSudoAuthFailure(null)).isFalse();
        }

        @Test
        @DisplayName("无关 stderr (e.g. unit 不存在报错) → false")
        void unrelatedStderr_false() {
            assertThat(RemoteFailureKeywords.isSudoAuthFailure(
                    "Failed to start nginx.service: Unit nginx.service not found.")).isFalse();
        }
    }

    // ============== isValidUnitName ==============

    @Nested
    @DisplayName("isValidUnitName: 注入防御")
    class UnitNameValidation {

        @ParameterizedTest
        @ValueSource(strings = {
                "nginx.service",
                "my-app-2.service",
                "getty@tty1.service",          // 模板实例 (含 @)
                "dbus.socket",
                "dev-sda.device",
                "systemd:unit:x",              // 含冒号合法字符
                "a"
        })
        @DisplayName("合法 unit 名 → true")
        void validNames(String name) {
            assertThat(SystemdCommands.isValidUnitName(name)).isTrue();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {
                "-leading-dash.service",       // 防参数注入
                ".hidden.service",             // 防隐藏文件式注入
                "nginx;rm -rf /",              // shell 元字符
                "nginx$(reboot)",              // 命令替换
                "nginx.service && echo pwned", // 空格 + 逻辑符
                "unit`id`.service",            // 反引号
                "a|b.service"                  // pipe
        })
        @DisplayName("非法 unit 名 → false")
        void invalidNames(String name) {
            assertThat(SystemdCommands.isValidUnitName(name)).isFalse();
        }

        @Test
        @DisplayName("长度 > 255 → false")
        void tooLong_false() {
            String name = "a".repeat(SystemdCommands.UNIT_NAME_MAX_LENGTH + 1) + ".service";
            assertThat(SystemdCommands.isValidUnitName(name)).isFalse();
        }

        @Test
        @DisplayName("长度 = 255 → true (边界)")
        void exactlyMaxLength_true() {
            String name = "a".repeat(SystemdCommands.UNIT_NAME_MAX_LENGTH);
            assertThat(SystemdCommands.isValidUnitName(name)).isTrue();
        }
    }
}
