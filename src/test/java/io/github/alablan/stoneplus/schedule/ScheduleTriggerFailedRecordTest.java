package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostOperationService;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation;
import io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckOperation;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.IProcessOperationService;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.schedule.service.ScheduleTargetResolver;
import io.github.alablan.stoneplus.schedule.service.ScheduleTriggerService;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.systemd.service.ISystemdOperationService;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.service.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ScheduleTriggerService#trigger} 分派链路异常 → 落 FAILED 可见记录 (纯 Mockito, 不碰 DB).
 * <p>
 * 回归背景 (2026-11-12 生产事故): task.config_json 溢出使 submitScheduled INSERT 必败,
 * 异常裸抛给 Quartz 只留服务端日志 — 调度在界面上静默死亡两天无人察觉.
 * 加固后: 分派链路任何异常由 trigger 兜底转 {@code submitScheduledFailed} 落 FAILED 终态.
 *
 * @author Yanglf
 */
class ScheduleTriggerFailedRecordTest {

    private static final String SCHEDULE_ID = "2120878556430376962";

    private ScheduledTaskMapper scheduledTaskMapper;
    private ScheduleTargetResolver targetResolver;
    private IAccountOperationService accountOperationService;
    private TaskService taskService;
    private ScheduleTriggerService triggerService;

    private ScheduledTask row;

    @BeforeEach
    void setUp() {
        scheduledTaskMapper = mock(ScheduledTaskMapper.class);
        targetResolver = mock(ScheduleTargetResolver.class);
        accountOperationService = mock(IAccountOperationService.class);
        taskService = mock(TaskService.class);
        StonePlusProperties properties = new StonePlusProperties();
        properties.getTask().getSchedule().setSkipIfRunning(false);

        // 分派链前置的 op bean: 只 stub name() 供 opNameEquals 比较
        CheckSshOperation checkSshOp = mock(CheckSshOperation.class);
        GetExpireTimeOperation getExpireTimeOp = mock(GetExpireTimeOperation.class);
        when(checkSshOp.name()).thenReturn("checkSsh");
        when(getExpireTimeOp.name()).thenReturn("getExpireTime");

        triggerService = new ScheduleTriggerService(
                scheduledTaskMapper, targetResolver, accountOperationService,
                mock(IHostOperationService.class), taskService, properties,
                checkSshOp, getExpireTimeOp, mock(ResetExpiryOperation.class),
                mock(CollectHostInfoOperation.class), mock(ProcessHealthCheckOperation.class),
                mock(ProcessDetailCollectOperation.class),
                mock(ProcessRestartOperation.class), mock(IProcessManagedService.class),
                mock(IProcessOperationService.class), mock(SystemdStatusSyncOperation.class),
                mock(SystemdRestartOperation.class), mock(ISystemdService.class),
                mock(ISystemdOperationService.class));

        row = new ScheduledTask();
        row.setId(SCHEDULE_ID);
        row.setName("勿删-全量SSH账号过期时间查询-每天");
        row.setOpName("getExpireTime");
        row.setTargetFilter(JsonUtils.toJson(TargetFilter.all()));
        row.setCronExpression("11 11 7 * * ?");
        row.setTimezone("Asia/Shanghai");
        row.setEnabled(true);
        row.setCreator("admin");
        when(scheduledTaskMapper.selectById(SCHEDULE_ID)).thenReturn(row);
    }

    @Test
    @DisplayName("提交异常 (config_json 溢出形态) → FAILED 终态记录, 不裸抛")
    void submitFailureLandsFailedRecord() {
        HostAccount account = new HostAccount();
        when(targetResolver.resolveAccountTargets(any())).thenReturn(List.of(account));
        when(accountOperationService.submitExpireScheduled(any(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("Data too long for column 'config_json'"));
        when(taskService.submitScheduledFailed(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new Task());

        assertThatCode(() -> triggerService.trigger(SCHEDULE_ID)).doesNotThrowAnyException();

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskService).submitScheduledFailed(eq(SCHEDULE_ID), eq("getExpireTime"),
                eq("admin"), errorCaptor.capture()); // operator = 调度创建者
        assertThat(errorCaptor.getValue())
                .contains("IllegalStateException")
                .contains("config_json");
    }

    @Test
    @DisplayName("提交成功 → 不写 FAILED 记录")
    void submitSuccessWritesNoFailedRecord() {
        HostAccount account = new HostAccount();
        when(targetResolver.resolveAccountTargets(any())).thenReturn(List.of(account));
        when(accountOperationService.submitExpireScheduled(any(), anyString(), anyString()))
                .thenReturn(mock(TaskVO.class));

        triggerService.trigger(SCHEDULE_ID);

        verify(taskService, never()).submitScheduledFailed(anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("兜底记录自身也失败 (如 DB 整体不可用) → 只留日志, 不掩盖原始异常")
    void recordFailureDoesNotMaskOriginal() {
        HostAccount account = new HostAccount();
        when(targetResolver.resolveAccountTargets(any())).thenReturn(List.of(account));
        when(accountOperationService.submitExpireScheduled(any(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("Data too long"));
        when(taskService.submitScheduledFailed(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> triggerService.trigger(SCHEDULE_ID)).doesNotThrowAnyException();
        verify(taskService).submitScheduledFailed(eq(SCHEDULE_ID), eq("getExpireTime"),
                eq("admin"), contains("Data too long"));
    }
}
