package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.start.SystemdStartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.systemd.ops.stop.SystemdStopOperation;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskCreateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskUpdateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskVO;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.service.ScheduledTaskService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.quartz.JobKey;
import org.quartz.SchedulerException;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * {@link ScheduledTaskService} CRUD IT (Service 层, 不含鉴权).
 * <p>
 * 覆盖: create (校验 + 注册 + creator) / update (reschedule) / delete / enable / disable /
 * detail (next/last fire) / list 过滤 / triggerNow / listTasks 执行历史.
 *
 * @author Yanglf
 */
class ScheduledTaskCrudIT extends IntegrationTestBase {

    @Autowired
    private ScheduledTaskService scheduleService;
    @Autowired
    private CheckSshOperation checkSshOp;
    @Autowired
    private CollectHostInfoOperation collectHostInfoOp;
    @Autowired
    private ResetExpiryOperation resetExpiryOp;
    @Autowired
    private SystemdStatusSyncOperation systemdStatusSyncOp;
    @Autowired
    private SystemdRestartOperation systemdRestartOp;
    @Autowired
    private SystemdStartOperation systemdStartOp;
    @Autowired
    private SystemdStopOperation systemdStopOp;

    private String jobGroup() {
        return stonePlusProperties.getTask().getSchedule().getJobGroup();
    }

    private boolean jobExists(String id) {
        try {
            return quartzScheduler.checkExists(JobKey.jobKey(id, jobGroup()));
        } catch (SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }

    private ScheduledTaskCreateRequest createReq(String name) {
        return new ScheduledTaskCreateRequest(
                name, checkSshOp.name(), TargetFilter.all(),
                "0 0 3 * * ?", "Asia/Shanghai");
    }

    @Test
    @DisplayName("create: 落库 + 注册 Quartz + creator + enabled=true + nextFireTime")
    void createRegisters() {
        ScheduledTaskVO vo = scheduleService.create(createReq("每日检查"), "yanglf");

        assertThat(vo.id()).isNotNull();
        assertThat(vo.enabled()).isTrue();
        assertThat(vo.creator()).isEqualTo("yanglf");
        assertThat(vo.opName()).isEqualTo(checkSshOp.name());
        assertThat(vo.targetFilter().mode()).isEqualTo(TargetFilter.TargetMode.ALL);
        assertThat(vo.timezone()).isEqualTo("Asia/Shanghai");
        assertThat(vo.nextFireTime()).isNotNull();
        assertThat(jobExists(vo.id())).isTrue();
    }

    @Test
    @DisplayName("create: 未注册 op -> TASK_OPERATION_NOT_FOUND")
    void createRejectsUnknownOp() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", "no-such-op", TargetFilter.all(),
                        "0 0 3 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未注册");
    }

    @Test
    @DisplayName("create: 非法 cron -> SCHEDULE_CRON_INVALID")
    void createRejectsBadCron() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", checkSshOp.name(), TargetFilter.all(),
                        "not-a-cron", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("cron");
    }

    @Test
    @DisplayName("create: SPECIFY 空 ids -> SCHEDULE_TARGET_INVALID")
    void createRejectsEmptySpecify() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", checkSshOp.name(),
                        TargetFilter.specify(List.of()), "0 0 3 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ids 不能为空");
    }

    @Test
    @DisplayName("create: EXPIRING_WITHIN + resetExpiry (延期) 合法创建 + round-trip")
    void createExpiringWithin() {
        ScheduledTaskVO vo = scheduleService.create(
                new ScheduledTaskCreateRequest("临期延期", resetExpiryOp.name(),
                        TargetFilter.expiringWithin(7), "0 0 2 * * ?", null), "yanglf");

        assertThat(vo.targetFilter().mode()).isEqualTo(TargetFilter.TargetMode.EXPIRING_WITHIN);
        assertThat(vo.targetFilter().expireWithinDays()).isEqualTo(7);
        assertThat(jobExists(vo.id())).isTrue();
    }

    @Test
    @DisplayName("create: EXPIRING_WITHIN + checkSsh -> SCHEDULE_TARGET_INVALID (仅 resetExpiry)")
    void createRejectsExpiringWithinForCheckOp() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", checkSshOp.name(),
                        TargetFilter.expiringWithin(7), "0 0 3 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅 resetExpiry");
    }

    @Test
    @DisplayName("create: EXPIRING_WITHIN + collectHostInfo -> SCHEDULE_TARGET_INVALID (仅 resetExpiry)")
    void createRejectsExpiringWithinForHostOp() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", collectHostInfoOp.name(),
                        TargetFilter.expiringWithin(7), "0 0 3 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅 resetExpiry");
    }

    @Test
    @DisplayName("create: SERVICE_REFERENCED + checkSsh 合法创建 + round-trip")
    void createServiceReferencedCheckSsh() {
        ScheduledTaskVO vo = scheduleService.create(
                new ScheduledTaskCreateRequest("服务引用账号校验", checkSshOp.name(),
                        TargetFilter.serviceReferenced(), "0 0 4 * * ?", null), "yanglf");

        assertThat(vo.targetFilter().mode()).isEqualTo(TargetFilter.TargetMode.SERVICE_REFERENCED);
        assertThat(jobExists(vo.id())).isTrue();
    }

    @Test
    @DisplayName("create: SERVICE_REFERENCED + resetExpiry/hostCollect -> SCHEDULE_TARGET_INVALID (仅 checkSsh)")
    void createRejectsServiceReferencedForOtherOps() {
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", resetExpiryOp.name(),
                        TargetFilter.serviceReferenced(), "0 0 4 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅 checkSsh");
        assertThatThrownBy(() -> scheduleService.create(
                new ScheduledTaskCreateRequest("x", collectHostInfoOp.name(),
                        TargetFilter.serviceReferenced(), "0 0 4 * * ?", null), "yanglf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅 checkSsh");
    }

    @Test
    @DisplayName("update: cron 变更 reschedule (nextFireTime 变化)")
    void updateReschedules() {
        ScheduledTaskVO created = scheduleService.create(createReq("改 cron"), "yanglf");
        long before = created.nextFireTime().toEpochMilli();

        ScheduledTaskVO updated = scheduleService.update(created.id(),
                new ScheduledTaskUpdateRequest("改 cron", null, "0 0/7 * * * ?", null));

        assertThat(updated.nextFireTime().toEpochMilli()).isNotEqualTo(before);
        assertThat(jobExists(created.id())).isTrue();
    }

    @Test
    @DisplayName("update: null 字段不改 (name/targetFilter 保留)")
    void updatePartial() {
        ScheduledTaskVO created = scheduleService.create(createReq("局部更新"), "yanglf");

        ScheduledTaskVO updated = scheduleService.update(created.id(),
                new ScheduledTaskUpdateRequest("新名字", null, null, null));

        assertThat(updated.name()).isEqualTo("新名字");
        assertThat(updated.opName()).isEqualTo(checkSshOp.name());
        assertThat(updated.targetFilter().mode()).isEqualTo(TargetFilter.TargetMode.ALL);
    }

    @Test
    @DisplayName("disable: 移除 Quartz job + nextFireTime null; enable: 重新注册")
    void disableThenEnable() {
        ScheduledTaskVO created = scheduleService.create(createReq("启停"), "yanglf");
        assertThat(jobExists(created.id())).isTrue();

        ScheduledTaskVO disabled = scheduleService.disable(created.id());
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.nextFireTime()).isNull();
        assertThat(jobExists(created.id())).isFalse();

        ScheduledTaskVO reEnabled = scheduleService.enable(created.id());
        assertThat(reEnabled.enabled()).isTrue();
        assertThat(reEnabled.nextFireTime()).isNotNull();
        assertThat(jobExists(created.id())).isTrue();
    }

    @Test
    @DisplayName("delete: 业务行删除 + Quartz job 移除 (历史 task 保留)")
    void deleteRemoves() {
        ScheduledTaskVO created = scheduleService.create(createReq("删除"), "yanglf");
        // 造一条执行历史 (空集 SKIPPED 直接落终态)
        scheduleService.triggerNow(created.id());
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, created.id()))).isEqualTo(1));

        scheduleService.delete(created.id());

        assertThat(jobExists(created.id())).isFalse();
        assertThatThrownBy(() -> scheduleService.detail(created.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
        // 历史 task 保留 (无 FK)
        long kept = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, created.id()));
        assertThat(kept).isEqualTo(1);
    }

    @Test
    @DisplayName("triggerNow: 立即触发落 task (SCHEDULED + scheduled_task_id)")
    void triggerNowCreatesTask() {
        ScheduledTaskVO created = scheduleService.create(createReq("手工触发"), "yanglf");

        scheduleService.triggerNow(created.id());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            Task task = taskService.findLatestByScheduledTaskId(created.id()).orElse(null);
            assertThat(task).isNotNull();
            assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
            assertThat(task.getScheduledTaskId()).isEqualTo(created.id());
            assertThat(task.getOperator()).isEqualTo("yanglf");
            // ALL 空集 (无账号) → SKIPPED 终态
            assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        });
    }

    @Test
    @DisplayName("listTasks: 执行历史分页反查")
    void listTasksHistory() {
        ScheduledTaskVO created = scheduleService.create(createReq("历史"), "yanglf");
        scheduleService.triggerNow(created.id());
        scheduleService.triggerNow(created.id());
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, created.id()))).isEqualTo(2));

        var page = scheduleService.listTasks(created.id(),
                io.github.alablan.stoneplus.common.base.PageQuery.defaultPage());
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.records()).extracting(TaskVO::getScheduledTaskId)
                .containsOnly(created.id());
    }

    @Test
    @DisplayName("list: name / opName / enabled 过滤")
    void listFilters() {
        scheduleService.create(createReq("过滤A"), "yanglf");
        scheduleService.create(createReq("过滤B"), "yanglf");
        ScheduledTaskVO off = scheduleService.create(createReq("过滤C"), "yanglf");
        scheduleService.disable(off.id());

        assertThat(scheduleService.list(io.github.alablan.stoneplus.common.base.PageQuery.defaultPage(),
                "过滤", null, null).total()).isEqualTo(3);
        assertThat(scheduleService.list(io.github.alablan.stoneplus.common.base.PageQuery.defaultPage(),
                null, checkSshOp.name(), null).total()).isEqualTo(3);
        assertThat(scheduleService.list(io.github.alablan.stoneplus.common.base.PageQuery.defaultPage(),
                null, null, true).total()).isEqualTo(2);
        assertThat(scheduleService.list(io.github.alablan.stoneplus.common.base.PageQuery.defaultPage(),
                null, null, false).total()).isEqualTo(1);
    }

    @Test
    @DisplayName("operationNames: registry.names() 含 4 个 op")
    void operationNames() {
        assertThat(scheduleService.operationNames())
                .contains("checkSsh", "getExpireTime", "resetExpiry", "collectHostInfo");
    }

    // ============== systemd 纳管 op 的定时接入 ==============

    private ScheduledTaskCreateRequest req(String opName, TargetFilter filter) {
        return new ScheduledTaskCreateRequest(
                "调度-" + opName, opName, filter, "0 0 3 * * ?", "Asia/Shanghai");
    }

    @Test
    @DisplayName("systemd 探活/重启 已在可调度白名单内 (用户创建调度时能选到)")
    void systemdSyncAndRestart_schedulable() {
        // 定时探活是 systemd 状态收敛的主手段, 定时重启是周期性运维 — 都必须可选
        assertThatCode(() -> scheduleService.create(
                req(systemdStatusSyncOp.name(), TargetFilter.all()), "tester"))
                .doesNotThrowAnyException();
        assertThatCode(() -> scheduleService.create(
                req(systemdRestartOp.name(), TargetFilter.all()), "tester"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("systemd 启停仍不可定时 (一次性动作, 创建了也永不执行)")
    void systemdStartAndStop_notSchedulable() {
        // 启停是"点一下做一次"的动作, 定时无意义; 且 ScheduleTriggerService 未注册分派,
        // 若放进去会造出"创建了但永远不跑"的僵尸调度 → 创建时即拒
        assertThatThrownBy(() -> scheduleService.create(
                req(systemdStartOp.name(), TargetFilter.all()), "tester"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SCHEDULE_TARGET_INVALID.getCode());
        assertThatThrownBy(() -> scheduleService.create(
                req(systemdStopOp.name(), TargetFilter.all()), "tester"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SCHEDULE_TARGET_INVALID.getCode());
    }

    @Test
    @DisplayName("systemd op 目标语义是纳管记录: LABEL 模式创建时即拒")
    void systemdOps_rejectLabelTarget() {
        // 纳管的标签是服务标签, 与主机/账号标签不同源, 没有 LABEL 语义
        assertThatThrownBy(() -> scheduleService.create(
                req(systemdStatusSyncOp.name(), TargetFilter.label(List.of("label-1"))), "tester"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SCHEDULE_TARGET_INVALID.getCode());
    }
}
