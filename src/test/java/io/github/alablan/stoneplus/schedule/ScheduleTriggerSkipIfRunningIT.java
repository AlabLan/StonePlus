package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.schedule.service.ScheduleTriggerService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * skipIfRunning=true 场景 (单独开属性, test profile 默认 false).
 * <p>
 * 防重入契约: 最新 task ∈ {PENDING, RUNNING} 时本轮跳过, cron 间隔 < 执行时长不堆积.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.task.schedule.skip-if-running=true"})
class ScheduleTriggerSkipIfRunningIT extends IntegrationTestBase {

    @Autowired
    private ScheduleTriggerService triggerService;
    @Autowired
    private ScheduledTaskMapper scheduledTaskMapper;
    @Autowired
    private CheckSshOperation checkSshOp;

    @Test
    @DisplayName("最新 task 仍 PENDING -> 本轮跳过, 不落新行")
    void skipWhenPending() {
        // 目标: 1 个真实账号 (IP 不可达 → task 停在 PENDING/RUNNING, 不会快速终态)
        HostAccount account = createAccount("10.9.9.1", "skip_target", AccountType.ROOT);

        ScheduledTask row = new ScheduledTask();
        row.setId(String.valueOf(IdWorker.getId()));
        row.setName("防重入调度");
        row.setOpName(checkSshOp.name());
        row.setTargetFilter(JsonUtils.toJson(TargetFilter.specify(List.of(account.getId()))));
        row.setCronExpression("0 0 0 1 1 ? 2099");
        row.setTimezone("Asia/Shanghai");
        row.setEnabled(true);
        row.setCreator("tester");
        scheduledTaskMapper.insert(row);

        // 第一轮: 触发落 1 行 PENDING (target 非空, worker 默认关)
        triggerService.trigger(row.getId());
        assertThat(taskService.findLatestByScheduledTaskId(row.getId())).isPresent();

        // 第二轮: 最新 task 仍 PENDING → 跳过, 总数不变
        triggerService.trigger(row.getId());
        long count = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, row.getId()));
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("最新 task 已终态 (SKIPPED) -> 正常落新行")
    void noSkipWhenTerminal() {
        ScheduledTask row = new ScheduledTask();
        row.setId(String.valueOf(IdWorker.getId()));
        row.setName("终态再触发");
        row.setOpName(checkSshOp.name());
        row.setTargetFilter(JsonUtils.toJson(TargetFilter.all()));
        row.setCronExpression("0 0 0 1 1 ? 2099");
        row.setTimezone("Asia/Shanghai");
        row.setEnabled(true);
        row.setCreator("tester");
        scheduledTaskMapper.insert(row);

        triggerService.trigger(row.getId()); // 空集 → SKIPPED 终态
        triggerService.trigger(row.getId()); // 终态不挡 → 再落一行

        long count = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, row.getId()));
        assertThat(count).isEqualTo(2);
    }
}
