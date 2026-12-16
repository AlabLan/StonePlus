package io.github.alablan.stoneplus.process.ops.bind;

import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 批量绑定 ResultHandler 分派单测 (2026-10-27).
 * <p>
 * 锁"未达成计入失败"后的落库语义: BIND_AMBIGUOUS/BIND_NO_MATCH 走
 * onFailure → applyBatchBindMiss (只回填 last_match_count, 业务态不动);
 * 真异常 (data 无 status) 不落库; BIND_OK 走 onSuccess → applyBatchBindOk.
 */
@ExtendWith(MockitoExtension.class)
class ProcessBindBatchResultHandlerTest {

    @Mock
    private IProcessManagedService processService;

    @InjectMocks
    private ProcessBindBatchResultHandler handler;

    private static final String PID = "pm-001";

    @Test
    void bindOk_onSuccess_appliesBind() {
        handler.onSuccess(outcome(bindOkData(true)), null);

        verify(processService).applyBatchBindOk(eq(PID), any(), any(), any());
        verify(processService, never()).applyBatchBindMiss(any(), anyInt());
    }

    @Test
    void ambiguous_onFailure_appliesMissOnly() {
        handler.onFailure(outcome(bindStatusData("BIND_AMBIGUOUS", 3)), null);

        verify(processService).applyBatchBindMiss(PID, 3);
        verify(processService, never()).applyBatchBindOk(any(), any(), any(), any());
    }

    @Test
    void noMatch_onFailure_appliesMissZero() {
        handler.onFailure(outcome(bindStatusData("BIND_NO_MATCH", 0)), null);

        verify(processService).applyBatchBindMiss(PID, 0);
    }

    @Test
    void realError_noData_noBusinessWrite() {
        // 匹配异常等真异常: data 无 status → 不落库 (绑定失败 ≠ 状态变更)
        TaskResult r = new TaskResult(new HostIdentity("127.0.0.1", "u", 22),
                false, "特征匹配异常: boom", new HashMap<>(),
                Optional.empty(), PID);
        handler.onFailure(new TaskOutcome(r, Instant.now(), Instant.now()), null);

        verify(processService, never()).applyBatchBindMiss(any(), anyInt());
        verify(processService, never()).applyBatchBindOk(any(), any(), any(), any());
    }

    @Test
    void skipped_onSuccess_noWrite() {
        handler.onSuccess(outcome(bindStatusData("SKIPPED", 0)), null);

        verify(processService, never()).applyBatchBindMiss(any(), anyInt());
        verify(processService, never()).applyBatchBindOk(any(), any(), any(), any());
    }

    // ============== helper ==============

    private static TaskOutcome outcome(TaskResult r) {
        return new TaskOutcome(r, Instant.now(), Instant.now());
    }

    private static TaskResult bindOkData(boolean withMeta) {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "BIND_OK");
        data.put("pid", 1001);
        if (withMeta) {
            data.put("winner", new ProcessCandidate(1001, 1, "app", "/opt",
                    "/opt", null, "10", "cmd"));
        }
        data.put("message", "已绑定");
        return new TaskResult(new HostIdentity("127.0.0.1", "u", 22),
                true, null, data, Optional.empty(), PID);
    }

    private static TaskResult bindStatusData(String status, int matchCount) {
        Map<String, Object> data = new HashMap<>();
        data.put("status", status);
        data.put("matchCount", matchCount);
        data.put("message", "msg");
        return new TaskResult(new HostIdentity("127.0.0.1", "u", 22),
                false, "msg", data, Optional.empty(), PID);
    }
}
