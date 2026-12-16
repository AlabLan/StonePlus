package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartBatchOperation.ProcessStartBatchTask;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 批量启动 op 单元测试 (2026-10-27).
 * <p>
 * mock SshConnection + ProcessPatternMatcher, 禁连真机. 覆盖:
 * 终局失败转 fail (START_NO_MATCH_TIMEOUT — data 原样保留, task 级
 * failedCount 如实计数) / 多候选 (待确认结局仍 success) /
 * 观察窗内命中 (START_MATCH_ACTIVE success) / SKIPPED 门不转 fail.
 */
@ExtendWith(MockitoExtension.class)
class ProcessStartBatchOperationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final String PROCESS_ID = "pm-001";

    // ============== 终局失败 → fail (data 保留) ==============

    @Test
    void noMatchTimeout_definitiveFailure_failsWithDataPreserved() {
        ProcessManaged pm = entity(ProcessBusinessState.STOPPED);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // 预匹配=0 + 观察窗 windowMs=0 (跳过轮询) → 窗口耗尽仍 0
        when(matcher.match(eq(conn), any())).thenReturn(List.of());

        TaskResult r = task(pm, matcher).doExecute(conn);

        assertThat(r.success()).isFalse();
        // data 原样保留 — handler.onFailure 按 code 落 FAILED, 文案不丢
        assertThat(r.data().get("code"))
                .isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat(String.valueOf(r.failureReason())).contains("未发现匹配进程");
        assertThat(r.targetId()).isEqualTo(PROCESS_ID);
    }

    // ============== 待确认结局仍 success ==============

    @Test
    void preMatchMulti_ambiguousOutcome_staysSuccess() {
        ProcessManaged pm = entity(ProcessBusinessState.STOPPED);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any()))
                .thenReturn(List.of(candidate(1001), candidate(1002)));

        TaskResult r = task(pm, matcher).doExecute(conn);

        // 多候选 = 特征不唯一待调整, 非终局失败 → success + data.code
        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code"))
                .isEqualTo(LastChangeCode.START_MATCH_MULTI.name());
    }

    @Test
    void matchActiveWithinWindow_success() {
        ProcessManaged pm = entity(ProcessBusinessState.STOPPED);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        // 第 1 次 = 预匹配 (0 候选, 才会执行命令); 第 2 次 = 观察轮询命中
        when(matcher.match(eq(conn), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(candidate(1001)));
        when(matcher.readProcMeta(conn, 1001)).thenReturn(null);

        TaskResult r = new ProcessStartBatchTask(IDENTITY, PROCESS_ID, pm, matcher,
                false, 200L, 1L, 100L).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("code"))
                .isEqualTo(LastChangeCode.START_MATCH_ACTIVE.name());
    }

    // ============== SKIPPED 门不转 fail ==============

    @Test
    void stateGateSkip_staysSuccessSkipped() {
        ProcessManaged pm = entity(ProcessBusinessState.ACTIVE);

        TaskResult r = task(pm, mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        // SKIPPED = 无操作不适用, 不是失败 — 保持 success (探活先例)
        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
    }

    // ============== helper ==============

    private static ProcessStartBatchTask task(ProcessManaged pm, ProcessPatternMatcher matcher) {
        // windowMs=0 → 预匹配=0 时直接落到"窗口耗尽仍 0"分支 (不烧等待)
        return new ProcessStartBatchTask(IDENTITY, PROCESS_ID, pm, matcher,
                false, 0L, 1L, 100L);
    }

    private static ProcessManaged entity(ProcessBusinessState state) {
        ProcessManaged pm = new ProcessManaged();
        pm.setId(PROCESS_ID);
        pm.setBusinessState(state);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/myapp");
        pm.setExecStart("java -jar /opt/myapp/app.jar");
        pm.setMatchPatternsJson("[\"java\",\"-jar\",\"myapp\"]");
        return pm;
    }

    private static ProcessCandidate candidate(int pid) {
        return new ProcessCandidate(pid, 1, "app", "/opt/myapp", "/opt/myapp",
                null, "10", "java -jar myapp.jar");
    }
}
