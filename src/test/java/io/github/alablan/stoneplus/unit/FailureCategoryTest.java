package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link FailureCategory#classify} 分类规则单元测试.
 * <p>
 * 覆盖矩阵:
 * <ul>
 *   <li>6 个 enum 值各自 2-4 种触发方式 (异常类型 + 错误消息)</li>
 *   <li>边界: null throwable / null message / 大小写不敏感</li>
 *   <li>catch-all: 无法识别 → UNKNOWN</li>
 * </ul>
 * <p>
 * 重要: 错误消息匹配基于 {@code message.toLowerCase()}, 大写也应命中.
 * 这是 contract 的一部分, 文案改了要同步更新.
 *
 * @author Yanglf
 */
class FailureCategoryTest {

    // ============== CONNECT_TIMEOUT ==============

    @ParameterizedTest(name = "SocketTimeoutException -> CONNECT_TIMEOUT [{0}]")
    @ValueSource(strings = {"timeout", "连接超时", "Connect timed out", "Read timed out"})
    @DisplayName("SocketTimeoutException 总返回 CONNECT_TIMEOUT, 不管 message 内容")
    void socketTimeoutAlwaysConnectTimeout(String ignored) {
        assertThat(FailureCategory.classify(new SocketTimeoutException(), ignored))
                .isEqualTo(FailureCategory.CONNECT_TIMEOUT);
    }

    @ParameterizedTest(name = "message 含 'timeout' -> CONNECT_TIMEOUT")
    @CsvSource({
            "Connection timeout after 5000ms",
            "Read Timeout",
            "TIMEOUT exceeded",
            "ssh connect 连接超时"})
    void messageTimeout(String message) {
        assertThat(FailureCategory.classify(new RuntimeException("any"), message))
                .isEqualTo(FailureCategory.CONNECT_TIMEOUT);
    }

    // ============== COMMAND_TIMEOUT ==============

    @ParameterizedTest(name = "命令级 timeout 消息 -> COMMAND_TIMEOUT")
    @CsvSource({
            "命令执行超时: sleep 10",
            "命令执行超时: cat /var/log/big.log",
            "命令执行被中断: long-running-cmd",
            "SshException: 命令执行超时: some-command"})
    @DisplayName("'命令执行超时/被中断' -> COMMAND_TIMEOUT (优先级高于通用 'timeout' 匹配)")
    void commandTimeoutByMessage(String message) {
        // 即使消息同时含 "timeout" 也不应误判为 CONNECT_TIMEOUT:
        // "命令执行超时" 明确说明连接已建立, 是命令执行阶段卡死 -> 目标机器负载问题
        assertThat(FailureCategory.classify(new RuntimeException("any"), message))
                .isEqualTo(FailureCategory.COMMAND_TIMEOUT);
    }

    @Test
    @DisplayName("'命令执行超时' 优先于 '连接超时' (同时含两个关键词)")
    void commandTimeoutBeatsConnectTimeout() {
        assertThat(FailureCategory.classify(new RuntimeException(),
                "命令执行超时: 连接超时阶段未发生"))
                .isEqualTo(FailureCategory.COMMAND_TIMEOUT);
    }

    // ============== AUTH_FAIL ==============

    @ParameterizedTest(name = "auth fail 消息 -> AUTH_FAIL")
    @CsvSource({
            "Auth fail",
            "auth failed for user root",
            "Permission denied (publickey,password)",
            "USERAUTH fail"})
    void authFailByMessage(String message) {
        assertThat(FailureCategory.classify(new RuntimeException("ssh"), message))
                .isEqualTo(FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("Permission denied 大小写不敏感")
    void authFailCaseInsensitive() {
        assertThat(FailureCategory.classify(new RuntimeException(), "PERMISSION DENIED"))
                .isEqualTo(FailureCategory.AUTH_FAIL);
    }

    // ============== PASSWORD_EXPIRED ==============

    @Test
    @DisplayName("'password has expired' -> PASSWORD_EXPIRED (优先级高于 AUTH_FAIL)")
    void passwordExpired() {
        assertThat(FailureCategory.classify(new RuntimeException(), "Your password has expired, please change it"))
                .isEqualTo(FailureCategory.PASSWORD_EXPIRED);
    }

    @Test
    @DisplayName("'password change required' 文案变体 -> PASSWORD_EXPIRED (2026-09-11 生产回归)")
    void passwordChangeRequiredVariant() {
        // OpenSSH 无 TTY 强制改密的另一种写法 (部分 PAM 版本只给这一句)
        assertThat(FailureCategory.classify(null, "Password change required but no TTY available"))
                .isEqualTo(FailureCategory.PASSWORD_EXPIRED);
    }

    // ============== classifyCommandOutput (exec exit != 0 无 Throwable 场景) ==============

    @Test
    @DisplayName("classifyCommandOutput: 生产真实 stderr (密码过期 + 无 TTY) -> PASSWORD_EXPIRED")
    void classifyCommandOutputPasswordExpired() {
        // 2026-09-11 生产案例: 密码过期后 SSH 认证虽通过, 会话被强制改密拦截,
        // echo OK / chage -l 均 exit=1 + 此 WARNING — 修复前被硬编码 UNKNOWN
        String stderr = "WARNING: Your password has expired.\nPassword change required but no TTY available.";
        assertThat(FailureCategory.classifyCommandOutput("", stderr))
                .isEqualTo(FailureCategory.PASSWORD_EXPIRED);
    }

    @Test
    @DisplayName("classifyCommandOutput: null stdout/stderr -> UNKNOWN (不抛)")
    void classifyCommandOutputNullSafe() {
        assertThat(FailureCategory.classifyCommandOutput(null, null))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    @Test
    @DisplayName("classifyCommandOutput: stderr 带网络错误关键词 -> NETWORK_ERROR")
    void classifyCommandOutputNetworkError() {
        assertThat(FailureCategory.classifyCommandOutput("", "cat: /etc/hosts: Connection refused"))
                .isEqualTo(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("classifyCommandOutput: 无法识别的输出 -> UNKNOWN")
    void classifyCommandOutputUnknown() {
        assertThat(FailureCategory.classifyCommandOutput("", "some random command failure"))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    // ============== TOO_MANY_AUTH_FAILURES ==============

    @Test
    @DisplayName("'Too many authentication failures' -> TOO_MANY_AUTH_FAILURES")
    void tooManyAuthFailures() {
        assertThat(FailureCategory.classify(new RuntimeException(), "Too many authentication failures for root"))
                .isEqualTo(FailureCategory.TOO_MANY_AUTH_FAILURES);
    }

    // ============== NETWORK_ERROR ==============

    @ParameterizedTest(name = "network error 消息 -> NETWORK_ERROR")
    @CsvSource({
            "Connection refused",
            "Unknown host: foo.example.com",
            "No route to host",
            "connect: connection refused"})
    void networkErrorByMessage(String message) {
        assertThat(FailureCategory.classify(new RuntimeException(), message))
                .isEqualTo(FailureCategory.NETWORK_ERROR);
    }

    // ============== UNKNOWN (catch-all) ==============

    @Test
    @DisplayName("无法识别的消息 -> UNKNOWN")
    void unknownByMessage() {
        assertThat(FailureCategory.classify(new RuntimeException(), "Some random failure"))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    @Test
    @DisplayName("null throwable + null message -> UNKNOWN")
    void nullArgsUnknown() {
        assertThat(FailureCategory.classify(null, null))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("空 / 空白 message -> UNKNOWN")
    void emptyMessage(String message) {
        assertThat(FailureCategory.classify(new RuntimeException("any"), message))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    // ============== 优先级 (谁先匹配谁) ==============

    @Test
    @DisplayName("'password has expired' 优先于 'auth fail' (同时含两个关键词)")
    void priorityPasswordExpiredOverAuthFail() {
        // 同时含 "password has expired" 和 "auth fail"
        // contract: PASSWORD_EXPIRED 应胜出 (实际代码顺序排第 2, AUTH_FAIL 排第 4)
        String msg = "password has expired; auth fail in /var/log/secure";
        assertThat(FailureCategory.classify(new RuntimeException(), msg))
                .isEqualTo(FailureCategory.PASSWORD_EXPIRED);
    }

    @Test
    @DisplayName("'Too many authentication failures' 优先于 'auth fail'")
    void priorityTooManyOverAuthFail() {
        String msg = "Too many authentication failures - auth fail for root";
        assertThat(FailureCategory.classify(new RuntimeException(), msg))
                .isEqualTo(FailureCategory.TOO_MANY_AUTH_FAILURES);
    }

    // ============== classifyFromThrowable (cause-chain 入口) ==============

    @Test
    @DisplayName("classifyFromThrowable: wrapper 含 'Auth fail' 的 cause -> AUTH_FAIL (核心回归用例)")
    void classifyFromThrowableLooksThroughCauses() {
        // 模拟 SshException 包装 JSchException "Auth fail" 的真实栈
        Throwable root = new RuntimeException("Auth fail");
        Throwable wrapped = new RuntimeException("SSH 连接失败: u@127.0.0.1:22", root);
        assertThat(FailureCategory.classifyFromThrowable(wrapped))
                .isEqualTo(FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("classifyFromThrowable: wrapper 含 'Connection refused' 的 cause -> NETWORK_ERROR")
    void classifyFromThrowableConnectionRefused() {
        Throwable root = new RuntimeException("Connection refused");
        Throwable wrapped = new RuntimeException("SSH 连接失败: u@127.0.0.1:22", root);
        assertThat(FailureCategory.classifyFromThrowable(wrapped))
                .isEqualTo(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("classifyFromThrowable: 3 层 wrapper 也能命中 (sftp 场景常见)")
    void classifyFromThrowableThreeLevels() {
        Throwable inner = new RuntimeException("timeout");
        Throwable mid = new RuntimeException("命令执行超时", inner);
        Throwable outer = new RuntimeException("Pipeline 异常", mid);
        // "命令执行超时" 优先于通用 "timeout" 匹配 -> COMMAND_TIMEOUT (非 CONNECT_TIMEOUT)
        assertThat(FailureCategory.classifyFromThrowable(outer))
                .isEqualTo(FailureCategory.COMMAND_TIMEOUT);
    }

    @Test
    @DisplayName("classifyFromThrowable: SocketTimeoutException 类型匹配优先于 message")
    void classifyFromThrowableTypeWinsOverMessage() {
        Throwable t = new SocketTimeoutException("read timeout");
        assertThat(FailureCategory.classifyFromThrowable(t))
                .isEqualTo(FailureCategory.CONNECT_TIMEOUT);
    }

    @Test
    @DisplayName("classifyFromThrowable: UnknownHostException 真实类型 + JSch wrapper (含 'Unknown host') → NETWORK_ERROR")
    void classifyFromThrowableUnknownHostJschnWrapper() {
        // JSch 真实行为: new JSchException("Unknown host: <host>", unknownHostException)
        // 关键词 "unknown host" 落在 wrapper message, 走 NETWORK_ERROR 分支
        Throwable root = new UnknownHostException("nonexistent.invalid");
        Throwable wrapped = new RuntimeException("Unknown host: nonexistent.invalid", root);
        assertThat(FailureCategory.classifyFromThrowable(wrapped))
                .isEqualTo(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("classifyFromThrowable: UnknownHostException 3 层 wrapper 仍能命中")
    void classifyFromThrowableUnknownHostThreeLevels() {
        // 模拟 SshException -> JSchException -> UnknownHostException 的真实 JSch 栈
        Throwable root = new UnknownHostException("nonexistent.invalid");
        Throwable mid = new RuntimeException("Unknown host: nonexistent.invalid", root);
        Throwable outer = new RuntimeException("SSH 连接失败: u@nonexistent.invalid:22", mid);
        assertThat(FailureCategory.classifyFromThrowable(outer))
                .isEqualTo(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("classifyFromThrowable: null 入参 → UNKNOWN")
    void classifyFromThrowableNullSafe() {
        assertThat(FailureCategory.classifyFromThrowable(null))
                .isEqualTo(FailureCategory.UNKNOWN);
    }

    @Test
    @DisplayName("joinCauseMessages: 多层非空 message 用空格拼接")
    void joinCauseMessagesCombinesAllLevels() {
        Throwable t = new RuntimeException("outer",
                new RuntimeException("middle",
                        new RuntimeException("inner")));
        assertThat(FailureCategory.joinCauseMessages(t))
                .isEqualTo("outer middle inner");
    }

    @Test
    @DisplayName("joinCauseMessages: 跳过空 / 空白 message 层")
    void joinCauseMessagesSkipsBlanks() {
        Throwable t = new RuntimeException("outer",
                new RuntimeException(" ",
                        new RuntimeException((String) null)));
        assertThat(FailureCategory.joinCauseMessages(t))
                .isEqualTo("outer");
    }

    // ============== formatCauseChain (给日志用, 多行倒序) ==============

    @Test
    @DisplayName("formatCauseChain: 倒序深度, 外层编号最大, 根因编号=1")
    void formatCauseChainReverseOrder() {
        Throwable root = new RuntimeException("root cause");
        Throwable mid = new RuntimeException("middle", root);
        Throwable outer = new RuntimeException("outer wrapper", mid);

        String result = FailureCategory.formatCauseChain(outer);

        // 外层标 3, 中间标 2, 根因标 1, 跟 JVM printStackTrace 方向一致
        assertThat(result).isEqualTo(
                "3 | outer wrapper\n" +
                "2 | middle\n" +
                "1 | root cause");
    }

    @Test
    @DisplayName("formatCauseChain: 单层异常, 编号=1")
    void formatCauseChainSingleLevel() {
        Throwable t = new RuntimeException("only one");
        assertThat(FailureCategory.formatCauseChain(t))
                .isEqualTo("1 | only one");
    }

    @Test
    @DisplayName("formatCauseChain: 跳过空 message 层, 编号基于 depth 位置而非行数")
    void formatCauseChainSkipsBlanks() {
        Throwable root = new RuntimeException("root");
        Throwable mid = new RuntimeException(" ", root);  // 空白 message, 被跳过
        Throwable outer = new RuntimeException("outer", mid);

        String result = FailureCategory.formatCauseChain(outer);

        // totalDepth=3, outer 在 depth=0 -> 编号 3, root 在 depth=2 -> 编号 1
        // 中间层被跳过, 编号 "3 -> 1" 中间有洞, 真实反映了 cause 链的层级结构
        assertThat(result).isEqualTo(
                "3 | outer\n" +
                "1 | root");
    }

    @Test
    @DisplayName("formatCauseChain: null 入参返回空串")
    void formatCauseChainNull() {
        assertThat(FailureCategory.formatCauseChain(null)).isEmpty();
    }

    // ============== formatCauseChainCompact (给 DB / API 用, 单行倒序) ==============

    @Test
    @DisplayName("formatCauseChainCompact: 倒序深度, 外层编号最大, 根因编号=1, 用 ' -> ' 连接")
    void formatCauseChainCompactReverseOrder() {
        Throwable root = new RuntimeException("root cause");
        Throwable mid = new RuntimeException("middle", root);
        Throwable outer = new RuntimeException("outer wrapper", mid);

        String result = FailureCategory.formatCauseChainCompact(outer);

        // 跟 formatCauseChain 多行版编号一一对应, 仅分隔符 / 前缀不同
        assertThat(result).isEqualTo(
                "[3] outer wrapper -> [2] middle -> [1] root cause");
    }

    @Test
    @DisplayName("formatCauseChainCompact: 单层异常, 编号=1")
    void formatCauseChainCompactSingleLevel() {
        Throwable t = new RuntimeException("only one");
        assertThat(FailureCategory.formatCauseChainCompact(t))
                .isEqualTo("[1] only one");
    }

    @Test
    @DisplayName("formatCauseChainCompact: 跳过空 message 层, 编号基于 depth 位置而非行数")
    void formatCauseChainCompactSkipsBlanks() {
        Throwable root = new RuntimeException("root");
        Throwable mid = new RuntimeException(" ", root);  // 空白 message, 被跳过
        Throwable outer = new RuntimeException("outer", mid);

        String result = FailureCategory.formatCauseChainCompact(outer);

        // totalDepth=3, outer 在 depth=0 -> 编号 3, root 在 depth=2 -> 编号 1
        // 中间层被跳过, "3 -> 1" 中间有洞, 真实反映 cause 链层级
        assertThat(result).isEqualTo("[3] outer -> [1] root");
    }

    @Test
    @DisplayName("formatCauseChainCompact: null 入参返回空串")
    void formatCauseChainCompactNull() {
        assertThat(FailureCategory.formatCauseChainCompact(null)).isEmpty();
    }

    @Test
    @DisplayName("formatCauseChainCompact: 与 formatCauseChain 编号 / 层数一致, 仅分隔符不同")
    void formatCauseChainCompactMatchesMultiLineStructure() {
        Throwable t = new RuntimeException("a",
                new RuntimeException("b",
                        new RuntimeException("c")));

        String multi = FailureCategory.formatCauseChain(t);
        String compact = FailureCategory.formatCauseChainCompact(t);

        // multi:   "3 | a\n2 | b\n1 | c"
        // compact: "[3] a -> [2] b -> [1] c"
        assertThat(multi.split("\n")).hasSize(3);
        assertThat(compact.split(" -> ")).hasSize(3);
        // 编号必须一致 (跟日志直接对照)
        assertThat(compact).contains("[3]", "[2]", "[1]");
    }
}
