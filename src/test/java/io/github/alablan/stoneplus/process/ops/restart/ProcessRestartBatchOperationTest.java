package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartBatchOperation.ProcessRestartBatchTask;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopTuning;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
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
 * 批量重启 op 单元测试 (2026-10-27).
 * <p>
 * mock SshConnection + ProcessPatternMatcher + ProcessHealthChecker,
 * 禁连真机. 覆盖: start 阶段终局失败转 fail (data 保留 — task 级
 * failedCount 如实计数) / SKIPPED 门不转 fail.
 * stop 阶段组合 (Support 真实现) 由既有 ProcessStopVerificationTest +
 * ProcessRestartVerificationTest 覆盖同一套 Support 语义.
 */
@ExtendWith(MockitoExtension.class)
class ProcessRestartBatchOperationTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final String PROCESS_ID = "pm-001";

    @Test
    void startPhaseNoMatch_definitiveFailure_failsWithDataPreserved() {
        // STOPPED + mainPid=null → 跳过 stop 阶段, 直接 start
        ProcessManaged pm = entity(ProcessBusinessState.STOPPED, null);
        SshConnection conn = mock(SshConnection.class);
        ProcessPatternMatcher matcher = mock(ProcessPatternMatcher.class);
        when(matcher.match(eq(conn), any())).thenReturn(List.of());

        TaskResult r = task(pm, matcher).doExecute(conn);

        assertThat(r.success()).isFalse();
        assertThat(r.data().get("code"))
                .isEqualTo(LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        assertThat(String.valueOf(r.failureReason())).contains("未发现匹配进程");
    }

    @Test
    void stateGateSkip_staysSuccessSkipped() {
        // DRAFT 不在 restart 候选 → SKIPPED (success, 非失败)
        ProcessManaged pm = entity(ProcessBusinessState.DRAFT, null);

        TaskResult r = task(pm, mock(ProcessPatternMatcher.class))
                .doExecute(mock(SshConnection.class));

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo("SKIPPED");
    }

    // ============== helper ==============

    private static ProcessRestartBatchTask task(ProcessManaged pm, ProcessPatternMatcher matcher) {
        // windowMs=0 → start 阶段预匹配=0 直接落"窗口耗尽仍 0"分支
        return new ProcessRestartBatchTask(IDENTITY, PROCESS_ID, pm, matcher,
                mock(ProcessHealthChecker.class), false, false,
                new StopTuning(0, 1, 100, 1, 1000, 0, 50L),
                0L, 1L, 100L);
    }

    private static ProcessManaged entity(ProcessBusinessState state, Integer mainPid) {
        ProcessManaged pm = new ProcessManaged();
        pm.setId(PROCESS_ID);
        pm.setBusinessState(state);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/myapp");
        pm.setExecStart("java -jar /opt/myapp/app.jar");
        pm.setMatchPatternsJson("[\"java\",\"-jar\",\"myapp\"]");
        pm.setMainPid(mainPid);
        return pm;
    }
}
