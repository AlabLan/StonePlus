package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 进程纳管 restart op 结果处理器.
 * <p>
 * 根据 {@link TaskOutcome} 的 data.code 分派 (v4 双 outcome, 2026-10-26):
 * <ul>
 *     <li>STOP_TIMEOUT / STOP_EXEC_FAILED (stop 阶段中止, 进程可能仍活) →
 *     {@code applyStopFailure} — FAILED + 保留 main_pid (不再落 STOPPED)</li>
 *     <li>STOP_VERIFY_FAILED (被守护拉起/多候选/验证未完成) →
 *     {@code applyStopVerifiedFailed} — 保持 ACTIVE ± 换绑新 PID</li>
 *     <li>START_MATCH_ACTIVE → {@code applyStartAutoBind} — 自动绑定 → ACTIVE</li>
 *     <li>其余 START_* → {@code applyRestartResult} — READY / UNTRACKED / FAILED</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessRestartResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessRestartConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessRestartConfig config) {
        try {
            TaskResult r = outcome.result();
            Map<String, Object> data = r.data();
            String codeStr = data.get("code") instanceof String
                    ? (String) data.get("code") : LastChangeCode.START_NO_MATCH_TIMEOUT.name();
            LastChangeCode code = parseCode(codeStr);

            // ===== stop 阶段中止 (v4 双 outcome) — 与 processStop 同语义落库 =====
            if (code == LastChangeCode.STOP_TIMEOUT || code == LastChangeCode.STOP_EXEC_FAILED) {
                // 没杀干净 → FAILED + 保留 main_pid (旧版落 STOPPED 是在"进程组已清理"假设下,
                // v4 中止意味着进程可能还活着, 不再作此声明)
                String message = data.get("message") instanceof String s && !s.isBlank() ? s
                        : "重启中止：旧进程停止未生效。";
                processService.applyStopFailure(config.getProcessId(), code, message);
                return;
            }
            if (code == LastChangeCode.STOP_VERIFY_FAILED) {
                // 被守护拉起 / 多候选 / 验证未完成 → 保持 ACTIVE ± 换绑新 PID (v3 同语义)
                int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 0;
                Integer newPid = data.get("newPid") instanceof Number n2 ? n2.intValue() : null;
                ProcessCandidate winner = data.get("winner") instanceof ProcessCandidate w ? w : null;
                ProcessCandidate.Meta meta = data.get("meta") instanceof ProcessCandidate.Meta m ? m : null;
                String message = data.get("message") instanceof String s && !s.isBlank() ? s
                        : "重启中止：旧进程停止未确认。";
                processService.applyStopVerifiedFailed(config.getProcessId(), matchCount, code,
                        message, newPid, winner, meta);
                return;
            }

            if (code == LastChangeCode.START_MATCH_ACTIVE) {
                // start 阶段: 命令执行后命中唯一候选 → 自动绑定 → ACTIVE (v2, 与 processStart 一致)
                Integer matchCount = data.get("matchCount") instanceof Integer
                        ? (Integer) data.get("matchCount") : 1;
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                String message = data.get("message") instanceof String s && !s.isBlank()
                        ? "restart: " + s
                        : "重启成功，已自动绑定并进入运行状态。";
                // debug 从 config 透传 (2026-09-10) — 调试期间重启验证可保持调试模式采集输出
                processService.applyStartAutoBind(config.getProcessId(), matchCount, code, message,
                        winner, meta, config.isDebug());
            } else {
                // start 阶段成功 (预匹配 READY / 候选 0/N 都算 "走完 start 流程") — 优先用 ProcessStartSupport 带出的文案
                Integer matchCount = data.get("matchCount") instanceof Integer
                        ? (Integer) data.get("matchCount") : 0;
                ProcessBusinessState newState = decideState(code);
                ProcessCandidate winner = (ProcessCandidate) data.get("winner");
                ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
                String message = data.get("message") instanceof String s && !s.isBlank()
                        ? "restart: " + s
                        : fallbackMessage(code, matchCount);
                processService.applyRestartResult(config.getProcessId(), matchCount,
                        newState, code, message, winner, meta);
            }
        } catch (Exception e) {
            log.error("[processRestart ResultHandler] onSuccess 失败: processId={}",
                    config.getProcessId(), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessRestartConfig config) {
        try {
            String reason = outcome.result().failureReason();
            // task 级异常 (中断/未预期) → 终态写入纪律: 不确定不落 STOPPED —
            // FAILED + 保留 main_pid (与 processStop 失败同语义), 探活/人工可接手
            processService.applyStopFailure(config.getProcessId(),
                    LastChangeCode.STOP_EXEC_FAILED,
                    "重启失败：" + (reason != null ? reason : "未知原因"));
        } catch (Exception e) {
            log.error("[processRestart ResultHandler] onFailure 失败: processId={}",
                    config.getProcessId(), e);
        }
    }

    private static LastChangeCode parseCode(String s) {
        try {
            return LastChangeCode.valueOf(s);
        } catch (Exception e) {
            return LastChangeCode.START_NO_MATCH_TIMEOUT;
        }
    }

    private static ProcessBusinessState decideState(LastChangeCode code) {
        return switch (code) {
            // 预匹配发现进程已在运行 (stop 没杀干净 / 守护拉起) → READY 等确认绑定
            case START_PRE_MATCH_READY -> ProcessBusinessState.READY;
            // restart 后候选=N: 曾 ACTIVE 重启, 追踪丢失 → UNTRACKED (语义区别于 DRAFT 草稿, 转移一致)
            case START_MATCH_MULTI -> ProcessBusinessState.UNTRACKED;
            default -> ProcessBusinessState.FAILED;  // START_NO_MATCH_TIMEOUT / START_EXEC_FAILED
        };
    }

    /** restart 兜底文案 (ProcessStartSupport 未带 message 时的防御) — 按 code 用户化, 不裸 code */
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