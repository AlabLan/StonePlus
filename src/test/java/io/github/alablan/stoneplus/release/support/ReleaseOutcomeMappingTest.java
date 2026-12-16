package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 启停结局映射全分支 (SPEC §6.2 STOP/START 行) — 红线断言:
 * I6 (停止未验证 → 失败) 与 D13 (预匹配命中 ≠ 启动成功).
 *
 * @author Yanglf
 */
class ReleaseOutcomeMappingTest {

    private static final HostIdentity ID = new HostIdentity("10.0.0.1", "app");

    // ============== STOP 六态 ==============

    @Test
    void stop_STOPPED与ALREADY_DEAD_继续() {
        ProcessStopSupport.StopOutcome stopped = new ProcessStopSupport.StopOutcome(
                ProcessStopSupport.StopStatus.STOPPED, LastChangeCode.STOPPED_BY_USER, "已停止", 100, 0, null, null, null);
        ProcessStopSupport.StopOutcome dead = new ProcessStopSupport.StopOutcome(
                ProcessStopSupport.StopStatus.ALREADY_DEAD, LastChangeCode.STOP_ALREADY_DEAD, "本就未运行", 100, 0, null, null, null);
        assertThat(ReleaseOutcomeMapping.stop(stopped)).isNull();
        assertThat(ReleaseOutcomeMapping.stop(dead)).isNull();
    }

    @Test
    void stop_ALIVE_STOP_FAILED() {
        ProcessStopSupport.StopOutcome alive = new ProcessStopSupport.StopOutcome(
                ProcessStopSupport.StopStatus.ALIVE, LastChangeCode.STOP_TIMEOUT, "进程仍存活", 100, 0, null, null, null);
        ReleaseOutcomeMapping.Failure f = ReleaseOutcomeMapping.stop(alive);
        assertThat(f).isNotNull();
        assertThat(f.category()).isEqualTo(ReleaseErrorCategory.STOP_FAILED);
        assertThat(f.message()).contains("存活");
    }

    @Test
    void stop_REBIND_DRIFT_MULTI_UNVERIFIABLE_STOP_VERIFY_FAILED() {
        for (ProcessStopSupport.StopStatus status : new ProcessStopSupport.StopStatus[] {
                ProcessStopSupport.StopStatus.REBIND, ProcessStopSupport.StopStatus.DRIFT_MULTI,
                ProcessStopSupport.StopStatus.UNVERIFIABLE}) {
            ProcessStopSupport.StopOutcome outcome = new ProcessStopSupport.StopOutcome(
                    status, LastChangeCode.STOP_VERIFY_FAILED, "停止未生效", 100, 2, null, null, null);
            ReleaseOutcomeMapping.Failure f = ReleaseOutcomeMapping.stop(outcome);
            assertThat(f).as("status=%s", status).isNotNull();
            assertThat(f.category()).isEqualTo(ReleaseErrorCategory.STOP_VERIFY_FAILED);
        }
    }

    // ============== START data.code ==============

    @Test
    void start_MATCH_ACTIVE_继续() {
        TaskResult r = TaskResult.success(ID, Map.of(
                "code", LastChangeCode.START_MATCH_ACTIVE.name(),
                "matchCount", 1, "winner", new Object(), "message", "已自动绑定"));
        assertThat(ReleaseOutcomeMapping.start(r)).isNull();
    }

    @Test
    void start_PRE_MATCH_READY_START_PRE_MATCH_OCCUPIED_D13红线() {
        TaskResult r = TaskResult.success(ID, Map.of(
                "code", LastChangeCode.START_PRE_MATCH_READY.name(),
                "matchCount", 1, "preMatch", true, "message", "启动前已发现进程在运行"));
        ReleaseOutcomeMapping.Failure f = ReleaseOutcomeMapping.start(r);
        assertThat(f).isNotNull();
        assertThat(f.category()).isEqualTo(ReleaseErrorCategory.START_PRE_MATCH_OCCUPIED);
    }

    @Test
    void start_MATCH_MULTI_START_AMBIGUOUS() {
        TaskResult pre = TaskResult.success(ID, Map.of(
                "code", LastChangeCode.START_MATCH_MULTI.name(), "matchCount", 3, "preMatch", true));
        TaskResult post = TaskResult.success(ID, Map.of(
                "code", LastChangeCode.START_MATCH_MULTI.name(), "matchCount", 2));
        assertThat(ReleaseOutcomeMapping.start(pre).category()).isEqualTo(ReleaseErrorCategory.START_AMBIGUOUS);
        assertThat(ReleaseOutcomeMapping.start(post).category()).isEqualTo(ReleaseErrorCategory.START_AMBIGUOUS);
    }

    @Test
    void start_NO_MATCH_TIMEOUT_START_FAILED() {
        TaskResult r = TaskResult.success(ID, Map.of(
                "code", LastChangeCode.START_NO_MATCH_TIMEOUT.name(),
                "matchCount", 0, "message", "观察 30 秒仍未发现匹配进程"));
        ReleaseOutcomeMapping.Failure f = ReleaseOutcomeMapping.start(r);
        assertThat(f).isNotNull();
        assertThat(f.category()).isEqualTo(ReleaseErrorCategory.START_FAILED);
    }

    @Test
    void start_TaskResultFail_按FailureCategory分派() {
        // 命令超时 → TIMEOUT
        TaskResult timeout = new TaskResult(ID, false, "观察轮询异常", Map.of(),
                Optional.of(FailureCategory.COMMAND_TIMEOUT), null);
        assertThat(ReleaseOutcomeMapping.start(timeout).category()).isEqualTo(ReleaseErrorCategory.TIMEOUT);
        // 其余 (COMMAND_FAILED / UNKNOWN) → START_FAILED
        TaskResult failed = new TaskResult(ID, false, "Pipeline 异常", Map.of(),
                Optional.of(FailureCategory.COMMAND_FAILED), null);
        assertThat(ReleaseOutcomeMapping.start(failed).category()).isEqualTo(ReleaseErrorCategory.START_FAILED);
        TaskResult unknown = new TaskResult(ID, false, "无法获取主机密码", Map.of(),
                Optional.of(FailureCategory.UNKNOWN), null);
        assertThat(ReleaseOutcomeMapping.start(unknown).category()).isEqualTo(ReleaseErrorCategory.START_FAILED);
    }

    @Test
    void start_无code数据_按NO_MATCH_TIMEOUT兜底() {
        TaskResult r = TaskResult.success(ID, Map.of());
        assertThat(ReleaseOutcomeMapping.start(r).category()).isEqualTo(ReleaseErrorCategory.START_FAILED);
    }
}
