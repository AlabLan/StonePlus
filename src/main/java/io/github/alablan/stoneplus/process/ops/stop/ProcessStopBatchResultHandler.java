package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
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
 * 进程纳管批量停止 op 结果处理器 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessStopResultHandler} 的两个差异: processId 从
 * {@code outcome.result().targetId()} 取; {@code data.status == SKIPPED} →
 * 不落库 (执行时新鲜重校验不合格的 item). 其余分派与单条一致:
 * STOP_VERIFY_FAILED → applyStopVerifiedFailed (保持 ACTIVE ± 换绑) /
 * 其余 code → applyStopResult (STOPPED); 失败 → applyStopFailure
 * (FAILED + 保留 main_pid, 超时归 STOP_TIMEOUT).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStopBatchResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessStopBatchConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessStopBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            if (ProcessBatchSupport.STATUS_SKIPPED.equals(data.get("status"))) {
                log.info("[processStopBatch] SKIPPED 不落库: processId={} msg={}",
                        processId, data.get("message"));
                return;
            }
            String codeStr = data.get("code") instanceof String
                    ? (String) data.get("code") : LastChangeCode.STOP_ALREADY_DEAD.name();
            LastChangeCode code;
            try {
                code = LastChangeCode.valueOf(codeStr);
            } catch (Exception e) {
                log.warn("[processStopBatch] 未知 code: {}", codeStr);
                code = LastChangeCode.STOP_ALREADY_DEAD;
            }
            if (code == LastChangeCode.STOP_VERIFY_FAILED) {
                // 停止后验证失败: 进程仍存活 (可能被守护拉起) — 保持 ACTIVE, 明确告警
                int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 1;
                Integer newPid = data.get("newPid") instanceof Number n2 ? n2.intValue() : null;
                ProcessCandidate winner = data.get("winner") instanceof ProcessCandidate w ? w : null;
                ProcessCandidate.Meta meta = data.get("meta") instanceof ProcessCandidate.Meta m ? m : null;
                String message = data.get("message") instanceof String s ? s
                        : "停止未生效：进程仍存活（可能被守护进程自动拉起）。请先禁用对应守护服务后再停止。";
                processService.applyStopVerifiedFailed(processId, matchCount, code, message,
                        newPid, winner, meta);
                return;
            }
            String message = data.get("message") instanceof String s ? s
                    : switch (code) {
                        case STOPPED_FORCE -> "进程已强制停止。";
                        case STOP_ALREADY_DEAD -> "停止时进程已不在运行。";
                        default -> "进程已停止。";
                    };
            processService.applyStopResult(processId, code, message);
        } catch (Exception e) {
            log.error("[processStopBatch ResultHandler] onSuccess 失败: processId={}",
                    processId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessStopBatchConfig config) {
        try {
            String reason = outcome.result().failureReason();
            // 业务态校验失败/命令失败走 STOP_EXEC_FAILED, 超时归 STOP_TIMEOUT (与单条同口径)
            LastChangeCode code = LastChangeCode.STOP_EXEC_FAILED;
            if (reason != null && reason.contains("超时")) {
                code = LastChangeCode.STOP_TIMEOUT;
            }
            processService.applyStopFailure(outcome.result().targetId(), code,
                    "停止失败：" + (reason != null ? reason : "未知原因"));
        } catch (Exception e) {
            log.error("[processStopBatch ResultHandler] onFailure 失败: processId={}",
                    outcome.result().targetId(), e);
        }
    }
}
