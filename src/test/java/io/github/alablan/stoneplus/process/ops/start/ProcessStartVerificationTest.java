package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartOperation.ProcessStartTask;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 进程纳管 start 预匹配 + 多轮轮询单元测试 (mock SshConnection + ProcessPatternMatcher, 不连真机).
 * <p>
 * 改造 v2 (2026-09-01): 覆盖预匹配短路 (候选=1→READY / 候选=N→DRAFT, 不执行启动命令) +
 * 候选=0 走启动命令 + 多轮轮询 (候选=1→READY / N→DRAFT / 窗口耗尽→FAILED) + exec 异常 / 轮询异常兜底.
 */
@ExtendWith(MockitoExtension.class)
class ProcessStartVerificationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final List<String> PATTERNS = List.of("java", "-jar");
    private static final ProcessCandidate WINNER = new ProcessCandidate(12345, 0, "root", "/opt/myapp",
            "/opt/myapp", "10:24", "00:05", "java -jar myapp.jar");
    private static final ProcessCandidate.Meta META = new ProcessCandidate.Meta("root", "/opt/myapp",
            Instant.ofEpochSecond(1787846656L), "java -jar myapp.jar");

    // ============== 预匹配短路 (候选≠0, 不执行启动命令) ==============

    @Test
    void preMatch_oneCandidate_returnsReadyWithoutExec() {
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(12345)))
                .thenReturn(META);

        TaskResult r = task(matcher).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_PRE_MATCH_READY.name());
        assertThat(data.get("matchCount")).isEqualTo(1);
        assertThat(data.get("preMatch")).isEqualTo(true);
        assertThat(data.get("winner")).isEqualTo(WINNER);
        assertThat(data.get("meta")).isEqualTo(META);
        // 预匹配=1 → 不执行启动命令
        verify(conn, never()).exec(anyString(), isNull(), anyLong());
    }

    @Test
    void preMatch_multiCandidates_returnsDraftWithoutExec() {
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(
                List.of(WINNER, new ProcessCandidate(12400, 12345, "root", "/opt/myapp", null,
                        "10:24", "00:05", "java -Xmx2g -jar myapp.jar")));

        TaskResult r = task(matcher).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_MATCH_MULTI.name());
        assertThat(data.get("matchCount")).isEqualTo(2);
        assertThat(data.get("preMatch")).isEqualTo(true);
        verify(conn, never()).exec(anyString(), isNull(), anyLong());
    }

    @Test
    void preMatchZero_noExecStart_returnsFailedWithClearMessage() {
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        TaskResult r = taskNoExecStart(matcher).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat(data.get("matchCount")).isEqualTo(0);
        assertThat((String) data.get("message")).contains("无启动命令");
        verify(conn, never()).exec(anyString(), isNull(), anyLong());
    }

    // ============== 多轮轮询 (候选=0 走启动命令后) ==============

    @Test
    void poll_firstRoundOneCandidate_returnsActiveAutoBindWithExec() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok("started\n"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // 预匹配=0 → 执行启动命令 → 第一轮轮询候选=1
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(12345)))
                .thenReturn(META);

        TaskResult r = task(matcher).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        // v2: 命令执行后命中唯一候选 → START_MATCH_ACTIVE (ResultHandler 自动绑定进 ACTIVE)
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        assertThat(data.get("matchCount")).isEqualTo(1);
        assertThat(data.get("preMatch")).isNull();  // 非预匹配
        // 执行了一次启动命令 + 匹配至少 2 次 (预匹配 + 轮询)
        verify(conn, times(1)).exec(anyString(), isNull(), anyLong());
        verify(matcher, atLeast(2)).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    @Test
    void poll_allZero_windowExhausted_returnsTimeoutFailed() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok("started\n"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        // 窗口 1ms → 一轮后立即结束
        TaskResult r = task(matcher, 1, 0).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat(data.get("matchCount")).isEqualTo(0);
    }

    @Test
    void debugStart_execCommand_redirectsToDeployLog() {
        // 调试启动 (2026-09-10): 下发的启动命令把 stdout/stderr 重定向到部署目录调试日志
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok("started\n"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(12345)))
                .thenReturn(META);

        ProcessStartTask t = new ProcessStartTask(IDENTITY, managed(), matcher, 1, 0, true);
        TaskResult r = t.doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        org.mockito.ArgumentCaptor<String> cmdCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(conn).exec(cmdCaptor.capture(), isNull(), anyLong());
        String startCmd = cmdCaptor.getValue();
        assertThat(startCmd).contains("> /opt/myapp/.stoneplus-debug-start.log 2>&1");
        assertThat(startCmd).doesNotContain("> /dev/null 2>&1");
        // .bashrc 注入仍存在 (路径 1)
        assertThat(startCmd).contains(". $HOME/.bashrc >/dev/null 2>&1 || true");
    }

    @Test
    void poll_multiCandidates_returnsDraft() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok("started\n"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // 预匹配=0, 轮询第一轮 0, 第二轮 N → DRAFT
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER, new ProcessCandidate(12400, 12345, "root", "/opt/myapp", null,
                        "10:24", "00:05", "java -Xmx2g -jar myapp.jar")));

        TaskResult r = task(matcher, 100, 0).doExecute(conn);

        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_MATCH_MULTI.name());
        assertThat(data.get("matchCount")).isEqualTo(2);
        assertThat(data.get("preMatch")).isNull();
    }

    // ============== exec / 轮询异常兜底 (v4 失败哲学: exec 后不确定 → 观察定生死) ==============

    @Test
    void execException_windowExhausted_returnsFailedWithAnomalyContext() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong()))
                .thenThrow(new io.github.alablan.stoneplus.ssh.core.SshException("连接超时"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // exec 异常 → 不立即判失败, 进观察轮询; 窗口耗尽仍 0 → FAILED + 异常上下文
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class))).thenReturn(List.of());

        TaskResult r = task(matcher).doExecute(conn);

        assertThat(r.success()).isTrue();  // task success, FAILED 是业务态 (ResultHandler 落)
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat((String) data.get("message")).contains("命令执行异常").contains("连接超时");
    }

    @Test
    void execException_butProcessAppeared_returnsActiveAutoBind() {
        SshConnection conn = mock(SshConnection.class);
        // exec "超时" (通道断开) — 但 setsid 已 fork, 进程实际起来了
        when(conn.exec(anyString(), isNull(), anyLong()))
                .thenThrow(new io.github.alablan.stoneplus.ssh.core.SshException("命令执行超时"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(WINNER));
        when(matcher.readProcMeta(any(SshConnection.class), org.mockito.ArgumentMatchers.eq(12345)))
                .thenReturn(META);

        TaskResult r = task(matcher).doExecute(conn);

        // 核心修复场景: exec 超时但实际启动成功 → 自动绑定 ACTIVE, 不再误判失败
        assertThat(r.success()).isTrue();
        Map<String, Object> data = r.data();
        assertThat(data.get("code")).isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
        assertThat(data.get("matchCount")).isEqualTo(1);
    }

    @Test
    void pollMatchException_returnsUnconfirmedFail() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), isNull(), anyLong())).thenReturn(ok("started\n"));
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // 预匹配=0 → exec 成功 → 轮询第一轮抛异常 → FAILED + "未确认"
        when(matcher.match(any(SshConnection.class), any(ProcessPatternSpec.class)))
                .thenReturn(List.of())
                .thenThrow(new io.github.alablan.stoneplus.common.exception.BusinessException(
                        io.github.alablan.stoneplus.common.response.ResultCode.HOST_EXEC_FAILED,
                        "特征匹配命令执行失败"));

        TaskResult r = task(matcher).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("未确认");
    }

    @Test
    void notStartableState_returnsFail() {
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        ProcessManaged p = managed();
        p.setBusinessState(ProcessBusinessState.ACTIVE);

        TaskResult r = new ProcessStartTask(IDENTITY, p, matcher, 1, 0).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("不允许重复启动");
        verify(matcher, never()).match(any(SshConnection.class), any(ProcessPatternSpec.class));
    }

    // ============== helper ==============

    private static SshConnection.CommandResult ok(String stdout) {
        return new SshConnection.CommandResult(0, stdout, "", 10);
    }

    /** 默认任务: 短窗口 (1ms/0ms) 避免烧满 20s */
    private static ProcessStartTask task(ProcessPatternMatcher matcher) {
        return new ProcessStartTask(IDENTITY, managed(), matcher, 1, 0);
    }

    /** 自定义窗口/间隔 */
    private static ProcessStartTask task(ProcessPatternMatcher matcher, long windowMs, long pollMs) {
        return new ProcessStartTask(IDENTITY, managed(), matcher, windowMs, pollMs);
    }

    /** execStart 为空 (纳管已运行入口) */
    private static ProcessStartTask taskNoExecStart(ProcessPatternMatcher matcher) {
        ProcessManaged p = managed();
        p.setExecStart(null);
        return new ProcessStartTask(IDENTITY, p, matcher, 1, 0);
    }

    private static ProcessManaged managed() {
        ProcessManaged p = new ProcessManaged();
        p.setId("process-1");
        p.setHostId("host-1");
        p.setAccountId("account-1");
        p.setName("myapp");
        p.setEntryMode(ProcessEntryMode.PENDING);
        p.setDeployPath("/opt/myapp");
        p.setExecStart("java -jar myapp.jar");
        p.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        p.setBusinessState(ProcessBusinessState.DRAFT);
        return p;
    }
}
