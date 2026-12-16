package io.github.alablan.stoneplus.process.ops;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.entity.ProcessOpItem;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessOpItemMapper;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.Task;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessOpItemWriter} 单元测试 — 探活连续健康压缩写入 (2026-11-10).
 * <p>
 * 覆盖: compact 命中 (合成 [compact] command_log + 剥 meta 的 result_data + hostId
 * 批量反查) / REBIND·开关关·非探活 op·非 ACTIVE 业务态·SSH 失败 全量写 /
 * 批量反查异常降级 (宁可多存不丢日志) / identity 缺失跳过 / SKIPPED 原语义.
 */
@ExtendWith(MockitoExtension.class)
class ProcessOpItemWriterTest {

    private static final HostIdentity IDENTITY = new HostIdentity("10.0.0.1", "appuser", 22);
    private static final String PROCESS_ID = "pm-001";
    private static final String HOST_ID = "host-001";
    private static final Instant START = Instant.parse("2026-11-10T00:00:00Z");
    private static final Instant END = Instant.parse("2026-11-10T00:00:01Z");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock
    private ProcessOpItemMapper itemMapper;
    @Mock
    private ProcessManagedMapper processMapper;
    @Captor
    private ArgumentCaptor<List<ProcessOpItem>> itemsCaptor;

    /** 真实 POJO, 默认 healthcheckCompactLog=true */
    private final StonePlusProperties properties = new StonePlusProperties();

    // ============== compact 命中 ==============

    @Test
    void healthCheckAlive_activeProcess_writesCompactItem() throws Exception {
        stubProcess(activeProcess());

        newWriter().write(healthCheckTask(), List.of(aliveOutcome()), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(item.getHostId()).isEqualTo(HOST_ID);
        assertThat(item.getSuccess()).isTrue();

        // command_log: 单条 [compact] 合成记录, 保留真实命令条数与总耗时 (45+52=97ms)
        JsonNode cmdLog = JSON.readTree(item.getCommandLog());
        assertThat(cmdLog.isArray()).isTrue();
        assertThat(cmdLog.size()).isEqualTo(1);
        assertThat(cmdLog.get(0).get("cmd").asText())
                .contains("[compact]").contains("2 条命令日志省略");
        assertThat(cmdLog.get(0).get("exit").asInt()).isZero();
        assertThat(cmdLog.get(0).get("ms").asLong()).isEqualTo(97L);

        // result_data: 剥 meta/winner, 留 status/message/matchCount + compact 标记
        JsonNode rd = JSON.readTree(item.getResultData());
        assertThat(rd.get("status").asText()).isEqualTo("ALIVE");
        assertThat(rd.get("message").asText()).isEqualTo("存活");
        assertThat(rd.get("matchCount").asInt()).isEqualTo(1);
        assertThat(rd.get("compact").asBoolean()).isTrue();
        assertThat(rd.has("meta")).isFalse();
        assertThat(rd.has("winner")).isFalse();
    }

    // ============== 全量写分支 (逐条拦截) ==============

    @Test
    void healthCheckRebind_writesFullItem() throws Exception {
        stubProcess(activeProcess());
        Map<String, Object> data = new HashMap<>();
        data.put("status", "REBIND");
        data.put("message", "漂移重绑");
        data.put("winner", Map.of("pid", 123));
        data.put("meta", Map.of("user", "appuser"));
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.success(IDENTITY, data, PROCESS_ID), START, END, sampleCmdLog());

        newWriter().write(healthCheckTask(), List.of(outcome), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        // REBIND 是换绑变更, 不压缩: winner/meta 原样保留, 无 compact 标记
        JsonNode rd = JSON.readTree(item.getResultData());
        assertThat(rd.get("status").asText()).isEqualTo("REBIND");
        assertThat(rd.has("winner")).isTrue();
        assertThat(rd.has("meta")).isTrue();
        assertThat(rd.has("compact")).isFalse();
        assertThat(JSON.readTree(item.getCommandLog()).size()).isEqualTo(2);
    }

    @Test
    void compactDisabled_writesFullItem() throws Exception {
        properties.getProcess().setHealthcheckCompactLog(false);
        stubProcess(activeProcess());

        newWriter().write(healthCheckTask(), List.of(aliveOutcome()), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(JSON.readTree(item.getResultData()).has("meta")).isTrue();
        assertThat(JSON.readTree(item.getCommandLog()).size()).isEqualTo(2);
    }

    @Test
    void nonHealthCheckOp_writesFullItem() throws Exception {
        stubProcess(activeProcess());

        newWriter().write(task("processStart"), List.of(aliveOutcome()), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(JSON.readTree(item.getResultData()).has("meta")).isTrue();
        assertThat(JSON.readTree(item.getCommandLog()).size()).isEqualTo(2);
    }

    @Test
    void businessStateNotActive_writesFullItem() throws Exception {
        ProcessManaged pm = activeProcess();
        pm.setBusinessState(ProcessBusinessState.FAILED);
        stubProcess(pm);

        newWriter().write(healthCheckTask(), List.of(aliveOutcome()), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(JSON.readTree(item.getResultData()).has("meta")).isTrue();
        assertThat(JSON.readTree(item.getCommandLog()).size()).isEqualTo(2);
    }

    @Test
    void sshFailure_writesFullItemWithoutData() {
        stubProcess(List.of());
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.fail(IDENTITY, "探活异常: connection reset",
                        FailureCategory.UNKNOWN, PROCESS_ID),
                START, END, List.of());

        newWriter().write(healthCheckTask(), List.of(outcome), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(item.getSuccess()).isFalse();
        assertThat(item.getHostId()).isNull();
        assertThat(item.getResultData()).isNull();      // data 空 → null (原语义)
        assertThat(item.getCommandLog()).isNull();      // cmdLog 空 → null (原语义)
    }

    @Test
    void batchLookupFailure_degradesToFullWrite() throws Exception {
        when(processMapper.selectBatchIds(anyCollection()))
                .thenThrow(new RuntimeException("db down"));

        newWriter().write(healthCheckTask(), List.of(aliveOutcome()), null);

        // 反查失败 → 降级: hostId 留空 + 全量写 (宁可多存不丢日志)
        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        assertThat(item.getHostId()).isNull();
        assertThat(JSON.readTree(item.getResultData()).has("meta")).isTrue();
        assertThat(JSON.readTree(item.getCommandLog()).size()).isEqualTo(2);
    }

    @Test
    void identityMissing_outcomeSkipped() {
        // collectResults 超时/取消分支无 identity → 不进 items (原语义)
        TaskOutcome outcome = new TaskOutcome(
                new TaskResult(null, true, null, Map.of(), Optional.empty(), null),
                START, END, List.of());

        newWriter().write(healthCheckTask(), List.of(outcome), null);

        verify(itemMapper, never()).batchInsert(anyList());
    }

    @Test
    void skippedOutcome_keepsLegacySemantics() throws Exception {
        ProcessManaged pm = activeProcess();
        pm.setBusinessState(ProcessBusinessState.DRAFT);
        stubProcess(pm);
        Map<String, Object> data = new HashMap<>();
        data.put("status", "SKIPPED");
        data.put("message", "非 ACTIVE 不探活");
        TaskOutcome outcome = new TaskOutcome(
                TaskResult.success(IDENTITY, data, PROCESS_ID), START, END, List.of());

        newWriter().write(healthCheckTask(), List.of(outcome), null);

        verify(itemMapper).batchInsert(itemsCaptor.capture());
        ProcessOpItem item = single(itemsCaptor.getValue());
        JsonNode rd = JSON.readTree(item.getResultData());
        assertThat(rd.get("status").asText()).isEqualTo("SKIPPED");
        assertThat(rd.has("compact")).isFalse();
        assertThat(item.getCommandLog()).isNull();      // probe 未执行命令, 原语义 null
    }

    // ============== helper ==============

    private ProcessOpItemWriter newWriter() {
        return new ProcessOpItemWriter(itemMapper, processMapper, properties);
    }

    private Task healthCheckTask() {
        return task("processHealthCheck");
    }

    private Task task(String opName) {
        Task t = new Task();
        t.setId("t-001");
        t.setOpName(opName);
        return t;
    }

    private ProcessManaged activeProcess() {
        ProcessManaged pm = new ProcessManaged();
        pm.setId(PROCESS_ID);
        pm.setHostId(HOST_ID);
        pm.setBusinessState(ProcessBusinessState.ACTIVE);
        return pm;
    }

    private void stubProcess(ProcessManaged pm) {
        stubProcess(List.of(pm));
    }

    private void stubProcess(List<ProcessManaged> rows) {
        when(processMapper.selectBatchIds(anyCollection())).thenReturn(rows);
    }

    private TaskOutcome aliveOutcome() {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "ALIVE");
        data.put("message", "存活");
        data.put("matchCount", 1);
        data.put("meta", Map.of("user", "appuser", "listeningPorts", List.of("8080")));
        return new TaskOutcome(
                TaskResult.success(IDENTITY, data, PROCESS_ID), START, END, sampleCmdLog());
    }

    private List<CommandRecord> sampleCmdLog() {
        return List.of(
                new CommandRecord(1, "kill -0 12345", 0, "OK", null, 45L, null),
                new CommandRecord(2, "ss -ltnp", 0, "State Recv-Q ...", null, 52L, null));
    }

    private ProcessOpItem single(List<ProcessOpItem> items) {
        assertThat(items).hasSize(1);
        return items.get(0);
    }
}
