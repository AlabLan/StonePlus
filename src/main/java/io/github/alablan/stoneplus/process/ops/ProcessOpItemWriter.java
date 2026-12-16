package io.github.alablan.stoneplus.process.ops;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.entity.ProcessOpItem;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessOpItemMapper;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.Task;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 进程纳管 op (processStart / processStop / processRestart / processHealthCheck)
 * 共用的 item 写入器.
 * <p>
 * 将 Pipeline 产出的 outcomes 构造为 {@link ProcessOpItem} 并批量插入 —
 * 让任务详情能像 checkSsh / collectHostInfo 一样展示"发起的命令 + 执行结果".
 * <p>
 * 泛型用基类 {@link SshOperationConfig}: processId 不从 config 取 (四个 config 类型不同),
 * 而从 {@link TaskResult#targetId()} 取 (各 op 的 targetId 统一返回 process_managed.id).
 *
 * <h2>探活连续健康压缩写入 (2026-11-10, stone-plus.process.healthcheck-compact-log)</h2>
 * 定时探活 × 大批量纳管下, ALIVE 轮的 command_log (含全机 ss -ltnp 输出, 可达 4KB 截断上限)
 * 与 result_data (meta 身份+端口快照) 逐轮重复落库是 process_op_item 体积主因.
 * 压缩判定 (逐 outcome 独立裁决, 仅对 processHealthCheck op 生效):
 * <ol>
 *     <li>开关开 ({@code healthcheckCompactLog})</li>
 *     <li>{@code r.success()} — SSH 执行成功 (拦异常轮)</li>
 *     <li>{@code data.status == "ALIVE"} — 拦 REBIND (换绑留全量存证) / SKIPPED / FAILED</li>
 *     <li>{@code businessState == ACTIVE} — 业务态在 ResultHandler 落库后已是本轮最新,
 *     探活异常/变更操作都会打破它, 故等价于"上轮探活也健康"</li>
 * </ol>
 * 命中后 command_log 写单条 "[compact]" 合成占位记录 (保留真实命令条数与总耗时),
 * result_data 剥 meta/winner 只留 status/message/matchCount + compact=true.
 * 任何判据拿不到 (pm 查不到 / status 异常形态) → 全量写 — 降级方向永远是多存, 不丢日志;
 * 压缩只发生在"连续健康区间"的中间段, 异常两端日志完整.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessOpItemWriter implements TaskItemWriter<SshOperationConfig> {

    /** 探活 op name — compact 判定只对本 op 生效 (对齐 ProcessHealthCheckOperation.name()) */
    private static final String HEALTH_CHECK_OP = "processHealthCheck";

    private final ProcessOpItemMapper processOpItemMapper;
    private final ProcessManagedMapper processManagedMapper;
    private final StonePlusProperties properties;

    @Override
    public void write(Task task, List<TaskOutcome> outcomes, SshOperationConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;

        // compact 只对探活 op 生效 (start/stop/restart 审计日志不动); 开关关 → 与历史行为一致
        boolean compactOp = properties.getProcess().isHealthcheckCompactLog()
                && HEALTH_CHECK_OP.equals(task.getOpName());

        // 批量装载 process_managed (一次查询替代逐 outcome selectById 的 N+1):
        // 服务 hostId 反查 (所有 op) + compact 判定 (探活 op 读 business_state)
        Map<String, ProcessManaged> pmMap = loadProcessMap(outcomes);

        Instant now = Instant.now();
        List<ProcessOpItem> items = new ArrayList<>(outcomes.size());

        for (TaskOutcome o : outcomes) {
            TaskResult r = o.result();
            HostIdentity identity = r.identity();
            if (identity == null) continue;  // collectResults 超时/取消分支无 identity

            ProcessOpItem item = new ProcessOpItem();
            item.setTaskId(task.getId());
            item.setOpName(task.getOpName());
            item.setProcessId(r.targetId());
            item.setIp(identity.ip());
            item.setUsername(identity.user());

            // hostId: 从批量装载结果取 (宽容, 允许 null)
            ProcessManaged pm = r.targetId() != null ? pmMap.get(r.targetId()) : null;
            if (pm != null) item.setHostId(pm.getHostId());

            // 结果
            item.setSuccess(r.success());
            item.setCategory(r.category().map(Enum::name).orElse(null));
            item.setErrorMessage(truncate(r.failureReason(), 2000));

            // compact 判定 (三条件缺一不可, 见类 javadoc)
            boolean compact = compactOp
                    && r.success()
                    && pm != null
                    && pm.getBusinessState() == ProcessBusinessState.ACTIVE
                    && "ALIVE".equals(r.data().get("status"));

            item.setResultData(compact
                    ? compactResultData(r.data())
                    : (r.data().isEmpty() ? null : JsonUtils.toJson(r.data())));

            // 命令日志 (LoggingSshConnection 采集; 无命令时 null)
            List<CommandRecord> cmdLog = o.commandLog();
            item.setCommandLog(compact
                    ? compactCommandLog(cmdLog)
                    : (cmdLog.isEmpty() ? null : JsonUtils.toJson(cmdLog)));

            // 计时
            item.setElapsedMs(o.elapsed().toMillis());
            item.setStartedAt(Objects.requireNonNullElse(o.startTime(), now));
            item.setFinishedAt(Objects.requireNonNullElse(o.endTime(), now));
            item.setCreateTime(now);

            items.add(item);
        }

        if (!items.isEmpty()) {
            processOpItemMapper.batchInsert(items);
            log.debug("[{}] 写入 {} 条 process_op_item", task.getOpName(), items.size());
        }
    }

    /**
     * 批量装载 outcomes 涉及的 process_managed 行 (key = process id).
     * <p>
     * 查询失败返回空 map — hostId 全留 null + compact 判定全 false (退化为全量写),
     * 对齐原 hostId 反查的宽容风格, 不影响落库主流程.
     */
    private Map<String, ProcessManaged> loadProcessMap(List<TaskOutcome> outcomes) {
        List<String> processIds = outcomes.stream()
                .map(o -> o.result().targetId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (processIds.isEmpty()) return Map.of();
        try {
            return processManagedMapper.selectBatchIds(processIds).stream()
                    .collect(Collectors.toMap(ProcessManaged::getId, Function.identity()));
        } catch (Exception e) {
            log.warn("批量反查 process_managed 失败, hostId 留空且探活压缩禁用: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * compact result_data: 只留 status / message / matchCount + compact 标记,
     * 剥掉 meta / winner 大对象 (连续健康时逐轮重复的全量快照).
     * status/message 是前端任务详情状态列/结果列的派生依赖 (processItemStatus /
     * processResultText), 必须保留; 业务态刷新 (applyHealthCheckAlive) 在本 writer
     * 之前已完成, 剥 meta 无任何逻辑影响.
     */
    private static String compactResultData(Map<String, Object> data) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (data.get("status") != null) m.put("status", data.get("status"));
        if (data.get("message") != null) m.put("message", data.get("message"));
        if (data.containsKey("matchCount")) m.put("matchCount", data.get("matchCount"));
        m.put("compact", true);
        return JsonUtils.toJson(m);
    }

    /**
     * compact command_log: 单条合成 {@link CommandRecord} 占位 — 提示"连续健康, 与上一轮一致",
     * 保留真实命令条数与总耗时 (exit=0, stdout/stderr 置空). 全量命令日志仍由
     * LoggingSshConnection 在内存采集, 只是不落库 (SSH 开销不变, 只省存储).
     */
    private static String compactCommandLog(List<CommandRecord> cmdLog) {
        long totalMs = cmdLog.stream().mapToLong(CommandRecord::ms).sum();
        CommandRecord marker = new CommandRecord(
                1,
                "[compact] 连续健康(ALIVE): 与上一轮探活一致, %d 条命令日志省略 (总耗时 %d ms)"
                        .formatted(cmdLog.size(), totalMs),
                0, null, null, totalMs, null);
        return JsonUtils.toJson(List.of(marker));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
