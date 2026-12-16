package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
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
 * 进程纳管批量重启 op 结果处理器 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessRestartResultHandler} 的两个差异: processId 从
 * {@code outcome.result().targetId()} 取; {@code data.status == SKIPPED} →
 * 不落库. 其余分派与单条一致 (v4 双 outcome):
 * STOP_TIMEOUT / STOP_EXEC_FAILED (stop 中止) → applyStopFailure
 * (FAILED + 保留 main_pid) / STOP_VERIFY_FAILED → applyStopVerifiedFailed
 * (保持 ACTIVE ± 换绑) / START_MATCH_ACTIVE → applyStartAutoBind /
 * 其余 START_* → applyRestartResult (READY / UNTRACKED / FAILED).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessRestartBatchResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessRestartBatchConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessRestartBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            if (ProcessBatchSupport.STATUS_SKIPPED.equals(data.get("status"))) {
                log.info("[processRestartBatch] SKIPPED 不落库: processId={} msg={}",
                        processId, data.get("message"));
                return;
            }
            String codeStr = data.get("code") instanceof String
                    ? (String) data.get("code") : LastChangeCode.START_NO_MATCH_TIMEOUT.name();
            LastChangeCode code;
            try {
                code = LastChangeCode.valueOf(codeStr);
            } catch (Exception e) {
                log.warn("[processRestartBatch] 未知 code: {}", codeStr);
                code = LastChangeCode.START_NO_MATCH_TIMEOUT;
            }

            // ===== stop 阶段中止 (双 outcome) — 与单条 restart 同语义落库 =====
            if (code == LastChangeCode.STOP_TIMEOUT || code == LastChangeCode.STOP_EXEC_FAILED) {
                String message = data.get("message") instanceof String s && !s.isBlank() ? s
                        : "重启中止：旧进程停止未生效。";
                processService.applyStopFailure(processId, code, message);
                return;
            }
            if (code == LastChangeCode.STOP_VERIFY_FAILED) {
                int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 0;
                Integer newPid = data.get("newPid") instanceof Number n2 ? n2.intValue() : null;
                ProcessCandidate winner = data.get("winner") instanceof ProcessCandidate w ? w : null;
                ProcessCandidate.Meta meta = data.get("meta") instanceof ProcessCandidate.Meta m ? m : null;
                String message = data.get("message") instanceof String s && !s.isBlank() ? s
                        : "重启中止：旧进程停止未确认。";
                processService.applyStopVerifiedFailed(processId, matchCount, code,
                        message, newPid, winner, meta);
                return;
            }

            if (code == LastChangeCode.START_MATCH_ACTIVE) {
                Integer matchCount = data.get("matchCount") instanceof Integer
                        ? (Integer) data.get("matchCount") : 1;
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                String message = data.get("message") instanceof String s && !s.isBlank()
                        ? "restart: " + s
                        : "重启成功，已自动绑定并进入运行状态。";
                processService.applyStartAutoBind(processId, matchCount, code, message,
                        winner, meta, config.isDebug());
            } else {
                Integer matchCount = data.get("matchCount") instanceof Integer
                        ? (Integer) data.get("matchCount") : 0;
                ProcessBusinessState newState = decideState(code);
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                String message = data.get("message") instanceof String s && !s.isBlank()
                        ? "restart: " + s
                        : fallbackMessage(code, matchCount);
                processService.applyRestartResult(processId, matchCount,
                        newState, code, message, winner, meta);
            }
        } catch (Exception e) {
            log.error("[processRestartBatch ResultHandler] onSuccess 失败: processId={}",
                    processId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessRestartBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            String codeStr = data.get("code") instanceof String s ? s : null;
            LastChangeCode code;
            try {
                code = codeStr != null ? LastChangeCode.valueOf(codeStr) : null;
            } catch (Exception e) {
                code = null;
            }
            // stop 阶段没杀干净 (ALIVE 中止由 op 侧转 fail, data 原样保留) —
            // FAILED + 保留 main_pid, 与原 onSuccess 对 STOP_TIMEOUT 的分派同语义
            if (code == LastChangeCode.STOP_TIMEOUT
                    || code == LastChangeCode.STOP_EXEC_FAILED) {
                String message = data.get("message") instanceof String s && !s.isBlank() ? s
                        : "重启中止：旧进程停止未生效。";
                processService.applyStopFailure(processId, code, message);
                return;
            }
            // start 阶段终局失败 (START_NO_MATCH_TIMEOUT 转 fail) — 与 onSuccess 同语义落 FAILED
            if (code == LastChangeCode.START_NO_MATCH_TIMEOUT) {
                Integer matchCount = data.get("matchCount") instanceof Integer i ? i : 0;
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                String message = data.get("message") instanceof String s && !s.isBlank()
                        ? "restart: " + s
                        : "重启后未发现匹配进程，已标记为启动失败。请检查启动命令与进程特征是否匹配。";
                processService.applyRestartResult(processId, matchCount,
                        ProcessBusinessState.FAILED, code, message, winner, meta);
                return;
            }
            // 其余 = 真异常 (task 级/pipeline 级, data 为空) — 终态写入纪律:
            // 不确定不落 STOPPED → FAILED + 保留 main_pid (与单条 restart 同语义)
            String reason = r.failureReason() != null ? r.failureReason() : "未知原因";
            processService.applyStopFailure(processId,
                    LastChangeCode.STOP_EXEC_FAILED,
                    "重启失败：" + reason);
        } catch (Exception e) {
            log.error("[processRestartBatch ResultHandler] onFailure 失败: processId={}",
                    processId, e);
        }
    }

    private static ProcessBusinessState decideState(LastChangeCode code) {
        return switch (code) {
            // 预匹配发现进程已在运行 (stop 没杀干净 / 守护拉起) → READY 等确认绑定
            case START_PRE_MATCH_READY -> ProcessBusinessState.READY;
            // restart 后候选=N: 曾 ACTIVE 重启, 追踪丢失 → UNTRACKED
            case START_MATCH_MULTI -> ProcessBusinessState.UNTRACKED;
            default -> ProcessBusinessState.FAILED;  // START_NO_MATCH_TIMEOUT / START_EXEC_FAILED
        };
    }

    private static String fallbackMessage(LastChangeCode code, int matchCount) {
        return switch (code) {
            case START_PRE_MATCH_READY -> "旧进程未完全停止或已被守护拉起，特征匹配到唯一进程，未重复启动。"
                    + "请在「特征匹配」中确认后重新绑定。";
            case START_MATCH_MULTI -> "旧进程未完全停止，特征匹配到 " + matchCount
                    + " 个进程，无法确定唯一接管目标，已转入追踪丢失。请在「特征匹配」中调整特征后重新绑定。";
            default -> "重启后未发现匹配进程，已标记为启动失败。请检查启动命令与进程特征是否匹配。";
        };
    }
}
