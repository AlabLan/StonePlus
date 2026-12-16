package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * restart op ResultHandler 分派单元测试 (v3, 2026-09-01).
 * <p>
 * 锁定 v4 双 outcome 语义 (2026-10-26):
 * <ul>
 *     <li>START_MATCH_ACTIVE (start 阶段命令执行后命中候选=1) → {@code applyStartAutoBind} → ACTIVE 自动绑定</li>
 *     <li>START_PRE_MATCH_READY (预匹配发现进程在运行) → {@code applyRestartResult} → READY</li>
 *     <li>START_MATCH_MULTI → UNTRACKED; START_NO_MATCH_TIMEOUT → FAILED</li>
 *     <li>STOP_TIMEOUT (stop 中止, 进程可能仍活) → applyStopFailure (FAILED + 保留 main_pid)</li>
 *     <li>STOP_VERIFY_FAILED (被守护拉起/多候选) → applyStopVerifiedFailed (ACTIVE ± 换绑)</li>
 *     <li>task 级异常 (onFailure) → applyStopFailure (不再落 STOPPED)</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ProcessRestartResultHandlerTest {

    private static final HostIdentity IDENTITY = new HostIdentity("127.0.0.1", "testuser", 22);
    private static final ProcessCandidate WINNER = new ProcessCandidate(12345, 0, "root", "/opt/myapp",
            "/opt/myapp", "10:24", "00:05", "java -jar myapp.jar");

    @Test
    void matchActive_dispatchesToApplyStartAutoBind() {
        // start 阶段命令执行后命中候选=1 → 自动绑定 ACTIVE (v3)
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 1);
        data.put("code", LastChangeCode.START_MATCH_ACTIVE.name());
        data.put("winner", WINNER);
        data.put("message", "启动命令已执行，特征匹配命中唯一进程 (PID=12345)，已自动绑定并进入运行状态。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStartAutoBind(eq("process-1"), eq(1), eq(LastChangeCode.START_MATCH_ACTIVE),
                eq("restart: 启动命令已执行，特征匹配命中唯一进程 (PID=12345)，已自动绑定并进入运行状态。"),
                eq(WINNER), isNull(), eq(false));
    }

    @Test
    void preMatchReady_dispatchesToApplyRestartResultReady() {
        // 预匹配发现旧进程没杀干净 → READY 等确认 (不重复启动)
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 1);
        data.put("code", LastChangeCode.START_PRE_MATCH_READY.name());
        data.put("winner", WINNER);
        data.put("message", "启动前已通过特征匹配发现进程在运行 (PID=12345)，未执行启动命令。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyRestartResult(eq("process-1"), eq(1), eq(ProcessBusinessState.READY),
                eq(LastChangeCode.START_PRE_MATCH_READY),
                eq("restart: 启动前已通过特征匹配发现进程在运行 (PID=12345)，未执行启动命令。"),
                eq(WINNER), isNull());
    }

    @Test
    void matchMulti_dispatchesToUntracked() {
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 2);
        data.put("code", LastChangeCode.START_MATCH_MULTI.name());
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyRestartResult(eq("process-1"), eq(2), eq(ProcessBusinessState.UNTRACKED),
                eq(LastChangeCode.START_MATCH_MULTI),
                eq("旧进程未完全停止，特征匹配到 2 个进程，无法确定唯一接管目标，已转入追踪丢失。"
                        + "请在「特征匹配」中调整特征后重新绑定。"),
                isNull(), isNull());
    }

    @Test
    void noMatchTimeout_dispatchesToFailed() {
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 0);
        data.put("code", LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyRestartResult(eq("process-1"), eq(0), eq(ProcessBusinessState.FAILED),
                eq(LastChangeCode.START_NO_MATCH_TIMEOUT),
                eq("重启后未发现匹配进程，已标记为启动失败。请检查启动命令与进程特征是否匹配。"),
                isNull(), isNull());
    }

    @Test
    void stopTimeout_dispatchesToApplyStopFailure_keepPid() {
        // v4 双 outcome: stop 阶段中止 (没杀干净) → FAILED + 保留 main_pid, 不再落 STOPPED
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("code", LastChangeCode.STOP_TIMEOUT.name());
        data.put("pid", 12345);
        data.put("message", "重启中止：旧进程 (PID=12345) 停止未生效，已保留运行状态。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStopFailure(eq("process-1"), eq(LastChangeCode.STOP_TIMEOUT),
                eq("重启中止：旧进程 (PID=12345) 停止未生效，已保留运行状态。"));
    }

    @Test
    void stopVerifyFailed_dispatchesToApplyStopVerifiedFailed() {
        // v4 双 outcome: stop 阶段中止 (被守护拉起) → 保持 ACTIVE + 换绑新 PID
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        Map<String, Object> data = new HashMap<>();
        data.put("code", LastChangeCode.STOP_VERIFY_FAILED.name());
        data.put("pid", 12345);
        data.put("matchCount", 1);
        data.put("newPid", 8888);
        data.put("message", "重启中止：停止未生效：进程被守护拉起。");
        handler.onSuccess(outcome(success(data)), config());

        verify(service).applyStopVerifiedFailed(eq("process-1"), eq(1),
                eq(LastChangeCode.STOP_VERIFY_FAILED),
                eq("重启中止：停止未生效：进程被守护拉起。"),
                eq(8888), isNull(), isNull());
    }

    @Test
    void onFailure_dispatchesToApplyStopFailure() {
        // v4 终态写入纪律: task 级异常不确定, 不落 STOPPED → FAILED + 保留 main_pid
        IProcessManagedService service = mock(IProcessManagedService.class);
        ProcessRestartResultHandler handler = new ProcessRestartResultHandler(service);

        TaskResult fail = TaskResult.fail(IDENTITY, "当前状态为 DRAFT，不允许重启。",
                FailureCategory.UNKNOWN, "process-1");
        handler.onFailure(outcome(fail), config());

        verify(service).applyStopFailure(eq("process-1"),
                eq(LastChangeCode.STOP_EXEC_FAILED), eq("重启失败：当前状态为 DRAFT，不允许重启。"));
    }

    // ============== helper ==============

    private static ProcessRestartConfig config() {
        ProcessRestartConfig c = new ProcessRestartConfig();
        c.setProcessId("process-1");
        return c;
    }

    private static TaskOutcome outcome(TaskResult result) {
        return new TaskOutcome(result, Instant.now().minusSeconds(1), Instant.now());
    }

    private static TaskResult success(Map<String, Object> data) {
        return TaskResult.success(IDENTITY, data, "process-1");
    }
}
