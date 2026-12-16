package io.github.alablan.stoneplus.process.ops.bind;

import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 进程纳管批量绑定 op 结果处理器 (2026-10-27).
 * <p>
 * 按 {@code data.status} 三分落库:
 * <ul>
 *     <li>BIND_OK (success) → {@code applyBatchBindOk}
 *     (先清后填重建身份 + main_pid + ACTIVE)</li>
 *     <li>BIND_AMBIGUOUS / BIND_NO_MATCH (<b>fail</b>, 2026-10-27 用户确认 —
 *     未达成计入任务失败) → onFailure 按 status 走 {@code applyBatchBindMiss}
 *     (落库语义与 success 路径完全一致: 不落业务态只回填 last_match_count)</li>
 *     <li>SKIPPED → 不落库 (执行时新鲜重校验不合格)</li>
 * </ul>
 * 匹配异常等真异常 (data 无 status) 不落业务态 — 绑定失败 ≠ 状态变更,
 * 原因随 item 行 (process_op_item) 审计.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessBindBatchResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessBindBatchConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessBindBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            String status = data.get("status") instanceof String s ? s : "";
            switch (status) {
                case ProcessBindBatchOperation.STATUS_BIND_OK -> {
                    ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                    ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                    String message = data.get("message") instanceof String s ? s : null;
                    processService.applyBatchBindOk(processId, winner, meta, message);
                }
                // 防御兜底: 未达成两态正常走 onFailure (op 侧转 fail);
                // 若未来直接以 success 形态到达, 同样只回填 last_match_count
                case ProcessBindBatchOperation.STATUS_BIND_AMBIGUOUS,
                     ProcessBindBatchOperation.STATUS_BIND_NO_MATCH -> {
                    int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 0;
                    processService.applyBatchBindMiss(processId, matchCount);
                }
                case ProcessBatchSupport.STATUS_SKIPPED -> log.info(
                        "[processBindBatch] SKIPPED 不落库: processId={} msg={}",
                        processId, data.get("message"));
                default -> log.warn("[processBindBatch] 未知 status: {} processId={}",
                        status, processId);
            }
        } catch (Exception e) {
            log.error("[processBindBatch ResultHandler] onSuccess 失败: processId={}",
                    processId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessBindBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            String status = data.get("status") instanceof String s ? s : "";
            // 未达成 (op 侧转 fail, data 原样保留) — 只回填 last_match_count,
            // 不落业务态 (与原 success 路径同语义)
            if (ProcessBindBatchOperation.STATUS_BIND_AMBIGUOUS.equals(status)
                    || ProcessBindBatchOperation.STATUS_BIND_NO_MATCH.equals(status)) {
                int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 0;
                processService.applyBatchBindMiss(processId, matchCount);
                return;
            }
            // 真异常 (匹配异常/task 级, data 无 status) — 绑定失败 ≠ 状态变更, 不落库
            log.warn("[processBindBatch] 绑定执行失败, 不落库: processId={} status={} reason={}",
                    processId, status, r.failureReason());
        } catch (Exception e) {
            log.error("[processBindBatch ResultHandler] onFailure 失败: processId={}",
                    processId, e);
        }
    }
}
