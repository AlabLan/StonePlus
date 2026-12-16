package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link io.github.alablan.stoneplus.task.service.TaskService} 定时专用方法 IT:
 * submitScheduled / submitScheduledSkipped / findLatestByScheduledTaskId.
 *
 * @author Yanglf
 */
class TaskServiceScheduledIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @Test
    @DisplayName("submitScheduled: SCHEDULED + scheduled_task_id + operator + triggerReason 落库")
    void submitScheduled() {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(List.of());

        Task task = taskService.submitScheduled(checkSshOp.name(), config, "scheduler-user",
                3, "schedule-123",
                Map.of("trigger", TaskTriggerReason.SCHEDULED_CRON.code()));

        Task loaded = taskService.getById(task.getId());
        assertThat(loaded.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
        assertThat(loaded.getScheduledTaskId()).isEqualTo("schedule-123");
        assertThat(loaded.getOperator()).isEqualTo("scheduler-user");
        assertThat(loaded.getTriggerReason()).isEqualTo("scheduled_cron");
        assertThat(loaded.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(loaded.getConfigJson()).contains("\"@type\":\"" + checkSshOp.name() + "\"");
    }

    @Test
    @DisplayName("submitScheduledSkipped: 直接落 SKIPPED 终态, findPending 不捞")
    void submitScheduledSkipped() {
        Task task = taskService.submitScheduledSkipped("schedule-123", checkSshOp.name(), "system:scheduled");

        Task loaded = taskService.getById(task.getId());
        assertThat(loaded.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(loaded.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
        assertThat(loaded.getTriggerReason()).isEqualTo("scheduled_cron");
        assertThat(loaded.getScheduledTaskId()).isEqualTo("schedule-123");
        assertThat(loaded.getTotalCount()).isZero();
        assertThat(loaded.getFinishedAt()).isNotNull();

        // SKIPPED 非 PENDING → Worker 永不捞 (无需新 SQL)
        assertThat(taskService.findPending(10))
                .extracting(Task::getId)
                .doesNotContain(task.getId());
    }

    @Test
    @DisplayName("findLatestByScheduledTaskId: 返回最近一次 (create_time DESC, id DESC 兜底)")
    void findLatestByScheduledTaskId() {
        Task first = taskService.submitScheduledSkipped("schedule-123", checkSshOp.name(), "u1");
        Task second = taskService.submitScheduledSkipped("schedule-123", checkSshOp.name(), "u2");

        Optional<Task> latest = taskService.findLatestByScheduledTaskId("schedule-123");
        assertThat(latest).isPresent();
        // snowflake id 递增, ORDER BY create_time DESC, id DESC → 最新插入在前
        assertThat(latest.get().getId()).isEqualTo(second.getId());
        assertThat(latest.get().getOperator()).isEqualTo("u2");

        // 无记录 → empty
        assertThat(taskService.findLatestByScheduledTaskId("no-such-schedule")).isEmpty();
        assertThat(taskService.findLatestByScheduledTaskId(null)).isEmpty();
        assertThat(first).isNotNull(); // 静音未使用
    }

    @Test
    @DisplayName("submitScheduledFailed: 直接落 FAILED 终态, error_message 截断落库, findPending 不捞")
    void submitScheduledFailed() {
        String longError = "X".repeat(2000);

        Task task = taskService.submitScheduledFailed("schedule-err", checkSshOp.name(),
                "system:scheduled", longError);

        Task loaded = taskService.getById(task.getId());
        assertThat(loaded.getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(loaded.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
        assertThat(loaded.getTriggerReason()).isEqualTo("scheduled_cron");
        assertThat(loaded.getScheduledTaskId()).isEqualTo("schedule-err");
        assertThat(loaded.getTotalCount()).isZero();
        assertThat(loaded.getErrorMessage()).hasSize(500); // 2000 → 截断 500, 防 TEXT 二次溢出
        assertThat(loaded.getFinishedAt()).isNotNull();

        // FAILED 非 PENDING → Worker 永不捞
        assertThat(taskService.findPending(10))
                .extracting(Task::getId)
                .doesNotContain(task.getId());
    }

    @Test
    @DisplayName("config_json 超 TEXT 上限 (>64KB, 2026-11-12 生产事故回归): MEDIUMTEXT 可写")
    void configJsonBeyondTextLimit() {
        // 复刻生产事故形态: 全量账号 1003 个, accountIds + accountIdByIdentityKey id→id 自映射
        // ≈ 66,267 字节 > TEXT 65,535 上限 → 事故时 INSERT 直接 Data too long
        List<String> ids = IntStream.rangeClosed(0, 1002)
                .mapToObj(i -> "1" + String.format("%018d", i))
                .toList();
        CheckSshConfig config = new CheckSshConfig();
        config.setAccountIds(ids);
        Map<String, String> selfMap = new LinkedHashMap<>();
        ids.forEach(id -> selfMap.put(id, id));
        config.setAccountIdByIdentityKey(selfMap);

        Task task = taskService.submitScheduled(checkSshOp.name(), config, "system:scheduled",
                ids.size(), "schedule-big",
                Map.of("trigger", TaskTriggerReason.SCHEDULED_CRON.code()));

        Task loaded = taskService.getById(task.getId());
        // 序列化体必须真的越过旧 TEXT 上限 (否则本用例没测到目标场景)
        assertThat(loaded.getConfigJson().length()).isGreaterThan(65535);
        assertThat(loaded.getStatus()).isEqualTo(TaskStatus.PENDING);
    }
}
