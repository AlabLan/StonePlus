package io.github.alablan.stoneplus.process.ops.bind;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.bind.ProcessBindBatchOperation.ProcessBindBatchTask;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批量绑定 op 单元测试 (2026-10-27) — 批量四件套里唯一的新业务逻辑.
 * <p>
 * mock SshConnection + ProcessPatternMatcher, 禁连真机. 覆盖:
 * 三分裁决 (BIND_OK success / BIND_AMBIGUOUS·BIND_NO_MATCH <b>fail 且 data
 * 保留</b> — 2026-10-27 用户确认未达成计入任务失败) + 执行时新鲜重校验
 * (已删 / 状态漂移 / 无特征草稿 → SKIPPED success) + 匹配异常 → fail 不落业务态.
 */
@ExtendWith(MockitoExtension.class)
class ProcessBindBatchOperationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final String PROCESS_ID = "pm-001";

    // ============== 三分裁决 ==============

    @Test
    void singleCandidate_binds() {
        ProcessManaged pm = entity(ProcessBusinessState.DRAFT);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any())).thenReturn(List.of(candidate(1001)));
        when(matcher.readProcMeta(conn, 1001)).thenReturn(null);

        TaskResult r = task(pm, matcher).doExecute(conn);

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo("BIND_OK");
        assertThat(r.data().get("pid")).isEqualTo(1001);
        assertThat(r.targetId()).isEqualTo(PROCESS_ID);
    }

    @Test
    void multiCandidates_ambiguous_failsWithDataPreserved() {
        ProcessManaged pm = entity(ProcessBusinessState.UNTRACKED);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any()))
                .thenReturn(List.of(candidate(1001), candidate(1002)));

        TaskResult r = task(pm, matcher).doExecute(conn);

        // 未达成计入任务失败 (对齐批量启动终局失败) — data 原样保留供
        // handler.onFailure 按 status 回填 last_match_count
        assertThat(r.success()).isFalse();
        assertThat(r.data().get("status")).isEqualTo("BIND_AMBIGUOUS");
        assertThat(r.data().get("matchCount")).isEqualTo(2);
        assertThat(String.valueOf(r.failureReason())).contains("2 个进程");
        // 歧义不读 /proc (无 winner)
        verify(matcher, never()).readProcMeta(any(), anyInt());
    }

    @Test
    void zeroCandidates_noMatch_failsWithDataPreserved() {
        ProcessManaged pm = entity(ProcessBusinessState.READY);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any())).thenReturn(List.of());

        TaskResult r = task(pm, matcher).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.data().get("status")).isEqualTo("BIND_NO_MATCH");
        assertThat(r.data().get("matchCount")).isEqualTo(0);
    }

    // ============== 执行时新鲜重校验 → SKIPPED (不落业务态) ==============

    @Test
    void deletedRecord_skipped() {
        // process = null (提交后已删) — SKIPPED 路径不触 SSH
        TaskResult r = new ProcessBindBatchTask(IDENTITY, PROCESS_ID, null,
                mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
        assertThat(String.valueOf(r.data().get("message"))).contains("已删除");
    }

    @Test
    void stateDriftedToActive_skipped() {
        ProcessManaged pm = entity(ProcessBusinessState.ACTIVE);

        TaskResult r = task(pm, mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
        assertThat(String.valueOf(r.data().get("message"))).contains("ACTIVE");
    }

    @Test
    void stateDriftedToFailed_skipped_failedExcludedFromBind() {
        ProcessManaged pm = entity(ProcessBusinessState.FAILED);

        TaskResult r = task(pm, mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        // FAILED 不在 bind 候选 (批量自动强绑可能掩盖真实故障, 冻结决策 #7)
        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
    }

    @Test
    void patternsEmpty_skipped() {
        ProcessManaged pm = entity(ProcessBusinessState.DRAFT);
        pm.setMatchPatternsJson(null);  // 无特征草稿 (手工 create 允许)

        TaskResult r = task(pm, mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
        assertThat(String.valueOf(r.data().get("message"))).contains("特征");
    }

    // ============== 匹配异常 → fail 不落业务态 ==============

    @Test
    void matchError_fails_noBusinessWrite() {
        ProcessManaged pm = entity(ProcessBusinessState.DRAFT);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any())).thenThrow(new BusinessException(30_100, "SSH 连接失败"));

        TaskResult r = task(pm, matcher).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(String.valueOf(r.failureReason())).contains("特征匹配异常");
    }

    // ============== helper ==============

    private static ProcessBindBatchTask task(ProcessManaged pm, ProcessPatternMatcher matcher) {
        return new ProcessBindBatchTask(IDENTITY, PROCESS_ID, pm, matcher);
    }

    private static ProcessManaged entity(ProcessBusinessState state) {
        ProcessManaged pm = new ProcessManaged();
        pm.setId(PROCESS_ID);
        pm.setBusinessState(state);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/myapp");
        pm.setMatchPatternsJson("[\"java\",\"-jar\",\"myapp\"]");
        return pm;
    }

    private static ProcessCandidate candidate(int pid) {
        return new ProcessCandidate(pid, 1, "app", "/opt/myapp", "/opt/myapp",
                null, "10", "java -jar myapp.jar");
    }
}
