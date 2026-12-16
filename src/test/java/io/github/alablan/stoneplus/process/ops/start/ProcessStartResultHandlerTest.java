package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * start op ResultHandler 按 code 分派单元测试 (v3, 2026-09-01).
 * <p>
 * 锁定 v3 核心语义:
 * <ul>
 *     <li>START_MATCH_ACTIVE (命令执行后命中候选=1) → {@code applyStartAutoBind} → ACTIVE 自动绑定</li>
 *     <li>START_PRE_MATCH_READY (预匹配发现已在运行, 未执行命令) → {@code applyStartResult} → READY</li>
 *     <li>START_MATCH_MULTI → DRAFT; START_NO_MATCH_TIMEOUT → FAILED; onFailure → applyStartFailure</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ProcessStartResultHandlerTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final ProcessCandidate WINNER = new ProcessCandidate(12345, 0, "root", "/opt/myapp",
            "/opt/myapp", "10:24", "00:05", "java -jar myapp.jar");

    @Test
    void matchActive_dispatchesToApplyStartAutoBind() {
        // 命令执行后命中候选=1 → 自动绑定 ACTIVE (v3 核心: 不再进 READY 等确认)
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 1);
        data.put("code", LastChangeCode.START_MATCH_ACTIVE.name());
        data.put("winner", WINNER);
        data.put("message", "启动命令已执行，特征匹配命中唯一进程 (PID=12345)，已自动绑定并进入运行状态。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStartAutoBind(eq("process-1"), eq(1), eq(LastChangeCode.START_MATCH_ACTIVE),
                eq("启动命令已执行，特征匹配命中唯一进程 (PID=12345)，已自动绑定并进入运行状态。"),
                eq(WINNER), isNull(), eq(false));
    }

    @Test
    void matchActive_debugConfig_passedThroughToApplyStartAutoBind() {
        // debug=true 从 config 透传 (2026-09-10) — 调试启动标记写 debug_running=true
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 1);
        data.put("code", LastChangeCode.START_MATCH_ACTIVE.name());
        data.put("winner", WINNER);
        handler.onSuccess(outcome(success(data)), debugConfig());

        verify(service).applyStartAutoBind(eq("process-1"), eq(1), eq(LastChangeCode.START_MATCH_ACTIVE),
                anyString(), eq(WINNER), isNull(), eq(true));
    }

    @Test
    void preMatchReady_dispatchesToApplyStartResultReady() {
        // 预匹配发现进程已在运行, 未执行命令 → READY + 引导确认绑定
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 1);
        data.put("code", LastChangeCode.START_PRE_MATCH_READY.name());
        data.put("winner", WINNER);
        data.put("message", "启动前已通过特征匹配发现进程在运行 (PID=12345)，未执行启动命令。"
                + "可进入「特征匹配」查看该进程详情，确认无误后再绑定接管。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStartResult(eq("process-1"), eq(1), eq(ProcessBusinessState.READY),
                eq(LastChangeCode.START_PRE_MATCH_READY),
                eq("启动前已通过特征匹配发现进程在运行 (PID=12345)，未执行启动命令。"
                        + "可进入「特征匹配」查看该进程详情，确认无误后再绑定接管。"),
                eq(WINNER), isNull());
    }

    @Test
    void matchMulti_dispatchesToDraft() {
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 2);
        data.put("code", LastChangeCode.START_MATCH_MULTI.name());
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStartResult(eq("process-1"), eq(2), eq(ProcessBusinessState.DRAFT),
                eq(LastChangeCode.START_MATCH_MULTI),
                eq("特征匹配到 2 个进程，无法确定唯一接管目标。请在「特征匹配」中调整特征后重试。"),
                isNull(), isNull());
    }

    @Test
    void noMatchTimeout_dispatchesToFailed() {
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 0);
        data.put("code", LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStartResult(eq("process-1"), eq(0), eq(ProcessBusinessState.FAILED),
                eq(LastChangeCode.START_NO_MATCH_TIMEOUT),
                eq("启动命令已执行，但未发现匹配进程，已标记为启动失败。请检查启动命令。"),
                isNull(), isNull());
    }

    @Test
    void onFailure_dispatchesToApplyStartFailure() {
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessStartResultHandler handler = new ProcessStartResultHandler(service);

        TaskResult fail = TaskResult.fail(IDENTITY, "exec 失败: 连接超时",
                io.github.alablan.stoneplus.ssh.core.FailureCategory.COMMAND_FAILED, "process-1");
        handler.onFailure(outcome(fail), config());

        verify(service).applyStartFailure(eq("process-1"), eq(0),
                eq(LastChangeCode.START_EXEC_FAILED), eq("启动失败：exec 失败: 连接超时"));
    }

    // ============== helper ==============

    private static ProcessStartConfig config() {
        ProcessStartConfig c = new ProcessStartConfig();
        c.setProcessId("process-1");
        return c;
    }

    private static ProcessStartConfig debugConfig() {
        ProcessStartConfig c = config();
        c.setDebug(true);
        return c;
    }

    private static TaskOutcome outcome(TaskResult result) {
        return new TaskOutcome(result, Instant.now().minusSeconds(1), Instant.now());
    }

    private static TaskResult success(Map<String, Object> data) {
        return TaskResult.success(IDENTITY, data, "process-1");
    }
}
