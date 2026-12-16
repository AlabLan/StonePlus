package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 进程纳管 stop op 结果处理器.
 * <p>
 * 根据 TaskResult.data.code 调用对应 Service.apply:
 * <ul>
 *     <li>SUCCESS + code=STOPPED_BY_USER / STOPPED_FORCE / STOP_ALREADY_DEAD → {@code applyStopResult}</li>
 *     <li>FAIL + code=STOP_TIMEOUT / STOP_EXEC_FAILED → {@code applyStopFailure}</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStopResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessStopConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessStopConfig config) {
        try {
            TaskResult r = outcome.result();
            Map<String, Object> data = r.data();
            String codeStr = data.get("code") instanceof String
                    ? (String) data.get("code") : LastChangeCode.STOP_ALREADY_DEAD.name();
            LastChangeCode code = parseCode(codeStr);
            if (code == LastChangeCode.STOP_VERIFY_FAILED) {
                // 停止后验证失败: 进程仍存活 (可能被 systemctl/守护进程拉起) — 保持 ACTIVE, 明确告警
                int matchCount = data.get("matchCount") instanceof Number n ? n.intValue() : 1;
                Integer newPid = data.get("newPid") instanceof Number n2 ? n2.intValue() : null;
                // v3: op 侧观察期命中 REBIND 时带回 winner + /proc meta — 换绑新 PID 顺手重建身份
                ProcessCandidate winner = data.get("winner") instanceof ProcessCandidate w ? w : null;
                ProcessCandidate.Meta meta = data.get("meta") instanceof ProcessCandidate.Meta m ? m : null;
                String message = data.get("message") instanceof String s ? s
                        : "停止未生效：进程仍存活（可能被守护进程自动拉起）。请先禁用对应守护服务后再停止。";
                processService.applyStopVerifiedFailed(config.getProcessId(), matchCount, code, message,
                        newPid, winner, meta);
                return;
            }
            // op 侧 (ProcessStopOperation) 始终带用户化 message — 这里只做防御性兜底 (避免裸 code 展示)
            String message = data.get("message") instanceof String s ? s
                    : switch (code) {
                        case STOPPED_FORCE -> "进程已强制停止。";
                        case STOP_ALREADY_DEAD -> "停止时进程已不在运行。";
                        default -> "进程已停止。";
                    };
            processService.applyStopResult(config.getProcessId(), code, message);
        } catch (Exception e) {
            log.error("[processStop ResultHandler] onSuccess 失败: processId={}",
                    config.getProcessId(), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessStopConfig config) {
        try {
            String reason = outcome.result().failureReason();
            // 业务态校验失败 (ACTIVE 非) 走 STOP_EXEC_FAILED (语义上"命令执行失败")
            LastChangeCode code = LastChangeCode.STOP_EXEC_FAILED;
            if (reason != null && reason.contains("超时")) {
                code = LastChangeCode.STOP_TIMEOUT;
            }
            processService.applyStopFailure(config.getProcessId(), code,
                    "停止失败：" + (reason != null ? reason : "未知原因"));
        } catch (Exception e) {
            log.error("[processStop ResultHandler] onFailure 失败: processId={}",
                    config.getProcessId(), e);
        }
    }

    private static LastChangeCode parseCode(String s) {
        try {
            return LastChangeCode.valueOf(s);
        } catch (Exception e) {
            return LastChangeCode.STOP_ALREADY_DEAD;
        }
    }
}