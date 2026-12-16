package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskCreateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskVO;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.service.ScheduledTaskService;
import io.github.alablan.stoneplus.schedule.service.ScheduleTriggerService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * 定时调度全链路 E2E: 业务表 → Quartz cron 自动触发 → task 链路落库 → 历史反查 → 停用守卫.
 * <p>
 * 类级开 {@code schedule.enabled=true} (启动 bootstrap 全量重建) + worker 自动 poll;
 * 调度目标用 SPECIFY 指向不存在的账号 ID → 触发时解析必为空集 → 每次触发落 SKIPPED 终态行,
 * 既不依赖 host_account 全表状态, 也不依赖 SSH 环境.
 * <p>
 * 2026-09-21 改: 原用 {@code TargetFilter.all()} 隐式假设"库里没有账号", 上一轮运行残留
 * 1 行 host_account 即让本用例从 SKIPPED 变 FAILED (解析到 1 个目标 → TCP 预检不可达).
 * 空集改为构造保证, 与库状态无关.
 * <p>
 * 守卫验证: disable 后 Quartz job 移除 (triggerNow 报 SCHEDULE_NOT_FOUND),
 * 直接调 triggerService.trigger (Job 侧同一入口) 也不落库.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.task.worker.scheduler-enabled=true",
        "stone-plus.task.schedule.enabled=true"
})
class ScheduledTaskE2EIT extends IntegrationTestBase {

    @Autowired
    private ScheduledTaskService scheduleService;
    @Autowired
    private ScheduleTriggerService triggerService;
    @Autowired
    private CheckSshOperation checkSshOp;

    @Test
    @DisplayName("cron 自动触发 -> SKIPPED 落库 -> 历史分页 -> disable 后守卫不落库")
    void cronFiresAndDisableGuards() throws InterruptedException {
        // 1) 创建调度: 每 2 秒触发一次. 目标 SPECIFY 指向不存在的账号 ID →
        // 触发时解析为空集 (宽容语义) → 每轮落 SKIPPED 终态行; 空集由构造保证.
        ScheduledTaskVO created = scheduleService.create(new ScheduledTaskCreateRequest(
                "E2E 定时检查", checkSshOp.name(), TargetFilter.specify(List.of("no-such-account-id")),
                "0/2 * * * * ?", "Asia/Shanghai"), "e2e-user");

        // 2) 等 cron 真触发: task 落库 (SKIPPED + SCHEDULED + scheduled_task_id + operator=creator)
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> {
                    Task task = taskService.findLatestByScheduledTaskId(created.id()).orElse(null);
                    assertThat(task).as("cron 触发后应有 task 落库").isNotNull();
                    assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
                    assertThat(task.getScheduledTaskId()).isEqualTo(created.id());
                    assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
                    assertThat(task.getOperator()).isEqualTo("e2e-user");
                });

        // 3) 执行历史分页反查
        var history = scheduleService.listTasks(created.id(),
                io.github.alablan.stoneplus.common.base.PageQuery.defaultPage());
        assertThat(history.total()).isGreaterThanOrEqualTo(1);
        assertThat(history.records()).allSatisfy(t -> {
            assertThat(t.getScheduledTaskId()).isEqualTo(created.id());
            assertThat(t.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
        });

        // 4) disable: Quartz job 移除, triggerNow 报 SCHEDULE_NOT_FOUND
        long countBeforeDisable = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, created.id()));
        scheduleService.disable(created.id());
        assertThatThrownBy(() -> scheduleService.triggerNow(created.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未注册");

        // 5) 守卫: Job 侧同一入口直接 trigger, disabled 行绝不落库 (同步调用, 无竞态)
        triggerService.trigger(created.id());
        assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, created.id()))).isEqualTo(countBeforeDisable);

        // 6) 等 ≥2 个 cron 周期确认 cron 不再触发.
        // 竞态说明: deleteJob 不中断已开始的 JobRunShell, disable 前恰好在飞的触发
        // 可能在 disable 后 ~1s 内落地 (计数 +1); 睡 4.2s 越过全部 in-flight 后计数必须等于禁用前
        Thread.sleep(4200);
        assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, created.id()))).isEqualTo(countBeforeDisable);
    }
}
