package io.github.alablan.stoneplus.process.ops.detailcollect;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation.CollectStatus;
import io.github.alablan.stoneplus.process.service.internal.ProcessDetailCollector;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessDetailCollectOperation} 任务级单测 — 防御/成功/全空/异常四路径.
 * mock 连接与采集器, 禁连真机.
 *
 * @author Yanglf
 */
class ProcessDetailCollectOperationTest {

    private final ProcessManagedMapper processMapper = mock(ProcessManagedMapper.class);
    private final ProcessDetailCollector collector = mock(ProcessDetailCollector.class);
    private final ProcessOpItemWriter itemWriter = mock(ProcessOpItemWriter.class);

    private final ProcessDetailCollectOperation operation = new ProcessDetailCollectOperation(
            processMapper, collector, mock(ProcessDetailCollectTargetResolver.class),
            mock(ProcessDetailCollectResultHandler.class), itemWriter);

    @Test
    void opMetadata_stable() {
        assertThat(operation.name()).isEqualTo("processDetailCollect");
        assertThat(operation.parallelResultDispatch()).isTrue();  // 单 task N 独立行, 与探活同画像
        assertThat(operation.perItemBudgetMillis()).isGreaterThanOrEqualTo(35_000);
    }

    @Test
    void task_notActive_successWithSkipped() {
        // 提交与执行间状态可能已变化: 非 ACTIVE → success + SKIPPED (ResultHandler 不落库)
        when(processMapper.selectById("p1")).thenReturn(process(ProcessBusinessState.DRAFT, null));
        SshTask task = operation.createTask(identity(), config("p1"));

        TaskResult r = task.execute(mock(SshConnection.class));

        assertThat(r.success()).isTrue();
        assertThat(r.targetId()).isEqualTo("p1");
        assertThat(r.data().get("status")).isEqualTo(CollectStatus.SKIPPED.name());
    }

    @Test
    void task_activePidBound_collected() {
        when(processMapper.selectById("p1")).thenReturn(process(ProcessBusinessState.ACTIVE, 1234));
        when(collector.collect(org.mockito.ArgumentMatchers.any(SshConnection.class), anyInt(),
                anyString())).thenReturn(rawSnapshot());
        SshTask task = operation.createTask(identity(), config("p1"));

        TaskResult r = task.execute(mock(SshConnection.class));

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo(CollectStatus.OK.name());
        assertThat(r.data().get("snapshot")).isInstanceOf(ProcessDetailSnapshot.class);
    }

    @Test
    void task_allProcReadsEmpty_skippedKeepStaleSnapshot() {
        // 全部 /proc 无输出 = 进程大概率已退出 → 不覆盖存量快照
        when(processMapper.selectById("p1")).thenReturn(process(ProcessBusinessState.ACTIVE, 1234));
        when(collector.collect(org.mockito.ArgumentMatchers.any(SshConnection.class), anyInt(),
                anyString())).thenReturn(null);
        SshTask task = operation.createTask(identity(), config("p1"));

        TaskResult r = task.execute(mock(SshConnection.class));

        assertThat(r.success()).isTrue();
        assertThat(r.data().get("status")).isEqualTo(CollectStatus.SKIPPED.name());
    }

    @Test
    void task_collectorThrows_failsWithoutBusinessChange() {
        when(processMapper.selectById("p1")).thenReturn(process(ProcessBusinessState.ACTIVE, 1234));
        when(collector.collect(org.mockito.ArgumentMatchers.any(SshConnection.class), anyInt(),
                anyString())).thenThrow(new RuntimeException("ssh channel boom"));
        SshTask task = operation.createTask(identity(), config("p1"));

        TaskResult r = task.execute(mock(SshConnection.class));

        assertThat(r.success()).isFalse();
        assertThat(r.failureReason()).contains("ssh channel boom");
        assertThat(r.targetId()).isEqualTo("p1");  // 失败也透传 targetId, 反查能命中
    }

    // ============== 构造辅助 ==============

    private static HostIdentity identity() {
        return new HostIdentity("10.0.0.1", "deploy", 22);
    }

    private static ProcessDetailCollectConfig config(String processId) {
        ProcessDetailCollectConfig config = new ProcessDetailCollectConfig();
        config.setProcessId(processId);
        return config;
    }

    private static ProcessManaged process(ProcessBusinessState state, Integer mainPid) {
        ProcessManaged pm = new ProcessManaged();
        pm.setId("p1");
        pm.setHostId("h1");
        pm.setAccountId("a1");
        pm.setDeployPath("/opt/app");
        pm.setBusinessState(state);
        pm.setMainPid(mainPid);
        return pm;
    }

    private static ProcessDetailSnapshot rawSnapshot() {
        return new ProcessDetailSnapshot(Instant.now(), 1234, null, null,
                null, null);
    }
}
