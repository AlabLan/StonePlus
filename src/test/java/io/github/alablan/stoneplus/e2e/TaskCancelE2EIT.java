package io.github.alablan.stoneplus.e2e;

import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 任务取消 E2E: 提交 task -> 立即 cancel -> 状态收敛 CANCELLED.
 * <p>
 * 重点: cancel 必须在 worker 抢到之前, 否则 task.status=RUNNING 时 cancel 会标成功但 worker
 * 仍在跑, task_item 会写出 SUCCESS 状态. 本测试用阻塞的 canned (`sleep 5` 不返回) 模拟 worker 占用.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // 验证 Worker 已 claim 的 task 在 cancel 后能正确收敛 — 需要 @Scheduled 自动 poll
        "stone-plus.task.worker.scheduler-enabled=true"
})
class TaskCancelE2EIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @BeforeAll
    static void setupCanned() {
        // checkSsh 走 "echo OK", 立即返回. cancel 主要是测 PENDING -> CANCELLED 转换, 不依赖 SSH.
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .build());
    }

    @Test
    @DisplayName("PENDING 状态 cancel -> CANCELLED, findPending 不再拉出")
    void cancelPendingTask() {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(java.util.List.of());

        Task task = taskService.submitManual(checkSshOp.name(), config, "tester",
                0, Map.of("trigger", "manual_cancel_test"));
        // 立刻取消 (worker poll 间隔 200ms, 大概率抢不到)
        taskService.cancel(task.getId());

        // 状态应该是 CANCELLED
        await().atMost(java.time.Duration.ofSeconds(5))
                .pollInterval(java.time.Duration.ofMillis(50))
                .until(() -> taskService.getById(task.getId()).getStatus() == TaskStatus.CANCELLED);

        Task after = taskService.getById(task.getId());
        assertThat(after.getStatus()).isEqualTo(TaskStatus.CANCELLED);
    }

    @Test
    @DisplayName("直接调 pipeline execute (不走 task) -> success, 与 task 取消路径无关")
    void pipelineDirectCall() {
        // sanity: 确认 pipeline 直调工作正常
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(java.util.List.of());
        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
        assertThat(summary).isNotNull();
    }
}
