package io.github.alablan.stoneplus.process.ops.start;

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
 * 进程纳管批量启动 op 结果处理器 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessStartResultHandler} 的三个差异:
 * <ul>
 *     <li>processId 从 {@code outcome.result().targetId()} 取 (批量 Resolver 注入;
 *     单条 handler 从 config 单值取 — 批量 config 无单值)</li>
 *     <li>{@code data.status == SKIPPED} → 不落库 (执行时新鲜重校验不合格的 item;
 *     业务态保持原样, 原因在 item 行上)</li>
 *     <li><b>终局失败走 onFailure</b> (2026-10-27): op 侧把 START_NO_MATCH_TIMEOUT
 *     转为 fail (data 原样保留), onFailure 按 code 落 FAILED — task 级
 *     failedCount/状态如实计数; onSuccess dispatch 的 FAILED 分支保留为防御兜底</li>
 * </ul>
 * 其余分派与单条一致: START_MATCH_ACTIVE → 自动绑定 ACTIVE /
 * START_PRE_MATCH_READY → READY / START_MATCH_MULTI → DRAFT.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStartBatchResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessStartBatchConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessStartBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            if (ProcessBatchSupport.STATUS_SKIPPED.equals(data.get("status"))) {
                // 执行时新鲜重校验不合格 — 不落业务态 (原因已随 item 落 process_op_item)
                log.info("[processStartBatch] SKIPPED 不落库: processId={} msg={}",
                        processId, data.get("message"));
                return;
            }
            dispatch(processId, data, config);
        } catch (Exception e) {
            log.error("[processStartBatch ResultHandler] onSuccess 失败: processId={}",
                    processId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessStartBatchConfig config) {
        TaskResult r = outcome.result();
        String processId = r.targetId();
        try {
            Map<String, Object> data = r.data();
            String codeStr = data.get("code") instanceof String s ? s : null;
            // 业务终局失败 (START_NO_MATCH_TIMEOUT 由 op 侧转 fail, data 原样保留) —
            // 与原 onSuccess 分派同语义落 FAILED (applyStartResult 非 applyStartFailure:
            // code 保持真实结论, 不改写成 START_EXEC_FAILED)
            if (LastChangeCode.START_NO_MATCH_TIMEOUT.name().equals(codeStr)) {
                Integer matchCount = data.get("matchCount") instanceof Integer i ? i : 0;
                String message = data.get("message") instanceof String s ? s : null;
                processService.applyStartResult(processId, matchCount,
                        ProcessBusinessState.FAILED, LastChangeCode.START_NO_MATCH_TIMEOUT,
                        message != null ? message
                                : "启动命令已执行，但未发现匹配进程，已标记为启动失败。请检查启动命令。",
                        null, null);
                return;
            }
            // 其余 = 真异常 (SSH/连接级, data 为空) → START_EXEC_FAILED
            String reason = r.failureReason() != null ? r.failureReason() : "未知原因";
            processService.applyStartFailure(processId, 0,
                    LastChangeCode.START_EXEC_FAILED,
                    "启动失败：" + reason);
        } catch (Exception e) {
            log.error("[processStartBatch ResultHandler] onFailure 失败: processId={}",
                    processId, e);
        }
    }

    private void dispatch(String processId, Map<String, Object> data,
                          ProcessStartBatchConfig config) {
        Integer matchCount = data.get("matchCount") instanceof Integer
                ? (Integer) data.get("matchCount") : 0;
        String codeStr = data.get("code") instanceof String
                ? (String) data.get("code") : LastChangeCode.START_NO_MATCH_TIMEOUT.name();
        LastChangeCode code;
        try {
            code = LastChangeCode.valueOf(codeStr);
        } catch (Exception e) {
            log.warn("[processStartBatch] 未知 code: {}", codeStr);
            code = LastChangeCode.START_NO_MATCH_TIMEOUT;
        }
        String message = data.get("message") instanceof String s ? s : null;

        // 1. 命令执行后命中唯一候选 → 自动绑定进 ACTIVE (v2 语义, 与单条一致)
        if (code == LastChangeCode.START_MATCH_ACTIVE) {
            ProcessCandidate winner = (ProcessCandidate) data.get("winner");
            ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
            processService.applyStartAutoBind(processId, matchCount, code,
                    message != null ? message : "启动命令已执行并匹配到唯一进程，已自动绑定并进入运行状态。",
                    winner, meta, config.isDebug());
            return;
        }

        // 2. 预匹配发现进程已在运行 → READY (未执行命令, 不写 main_pid)
        if (code == LastChangeCode.START_PRE_MATCH_READY) {
            ProcessCandidate winner = (ProcessCandidate) data.get("winner");
            ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
            processService.applyStartResult(processId, matchCount,
                    ProcessBusinessState.READY, code,
                    message != null ? message : "启动前已发现进程在运行，未执行启动命令，请确认后绑定。",
                    winner, meta);
            return;
        }

        // 3. 多候选 → DRAFT
        if (code == LastChangeCode.START_MATCH_MULTI) {
            processService.applyStartResult(processId, matchCount,
                    ProcessBusinessState.DRAFT, code,
                    message != null ? message : "特征匹配到 " + matchCount
                            + " 个进程，无法确定唯一接管目标。请在「特征匹配」中调整特征后重试。", null, null);
            return;
        }

        // 4. 窗口耗尽仍无候选 → FAILED
        processService.applyStartResult(processId, matchCount,
                ProcessBusinessState.FAILED, code,
                message != null ? message : "启动命令已执行，但未发现匹配进程，已标记为启动失败。请检查启动命令。",
                null, null);
    }
}
