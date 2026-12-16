package io.github.alablan.stoneplus.process.ops.start;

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
 * 进程纳管 start op 结果处理器.
 * <p>
 * 根据 {@link TaskOutcome} 的 data.code 分派 (v2, 2026-09-01):
 * <ul>
 *     <li>outcome.result.success() == false → {@code applyStartFailure}</li>
 *     <li>code=START_MATCH_ACTIVE (命令执行后命中唯一候选) → {@code applyStartAutoBind} →
 *     <strong>自动绑定 PID → ACTIVE 运行态</strong>, 无需用户再确认</li>
 *     <li>code=START_PRE_MATCH_READY (预匹配发现进程已在运行, 未执行命令) → {@code applyStartResult}
 *     (state=READY, 不写 main_pid, 变更原因/详情引导确认绑定)</li>
 *     <li>code=START_MATCH_MULTI → {@code applyStartResult} (state=DRAFT)</li>
 *     <li>code=START_NO_MATCH_TIMEOUT → {@code applyStartResult} (state=FAILED)</li>
 * </ul>
 * <p>
 * op 侧 ({@link ProcessStartSupport}) 始终携带 {@code message} 覆盖默认文案 — 「未执行启动命令」与
 * 「已自动绑定」的语义说明都在变更原因/详情里可见.
 *
 * <h2>为什么走 Service.apply 而不是直调 mapper</h2>
 * <ul>
 *     <li>保留乐观锁 (Service 内 getById → 改字段 → updateById)</li>
 *     <li>事务边界清晰 (Service 方法自带 {@code @Transactional})</li>
 *     <li>不破坏 v1 CRUD 的"业务态字段只能由 SSH 链路写入"语义约束</li>
 * </ul>
 *
 * <h2>错误兜底</h2>
 * apply 失败仅 log error (不抛) — 避免坏 handler 影响整批 (SshTaskPipeline.dispatchResult 也会 catch 一次).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStartResultHandler implements
        io.github.alablan.stoneplus.ssh.core.ResultHandler<ProcessStartConfig> {

    private final IProcessManagedService processService;

    @Override
    public void onSuccess(TaskOutcome outcome, ProcessStartConfig config) {
        try {
            dispatch(outcome.result(), config);
        } catch (Exception e) {
            log.error("[processStart ResultHandler] onSuccess 失败: taskId={} processId={}",
                    outcome.result().targetId(), config.getProcessId(), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ProcessStartConfig config) {
        try {
            TaskResult r = outcome.result();
            String reason = r.failureReason() != null ? r.failureReason() : "未知原因";
            processService.applyStartFailure(config.getProcessId(), 0,
                    LastChangeCode.START_EXEC_FAILED,
                    "启动失败：" + reason);
        } catch (Exception e) {
            log.error("[processStart ResultHandler] onFailure 失败: taskId={} processId={}",
                    outcome.result().targetId(), config.getProcessId(), e);
        }
    }

    private void dispatch(TaskResult result, ProcessStartConfig config) {
        Map<String, Object> data = result.data();
        Integer matchCount = data.get("matchCount") instanceof Integer
                ? (Integer) data.get("matchCount") : 0;
        String codeStr = data.get("code") instanceof String
                ? (String) data.get("code") : LastChangeCode.START_NO_MATCH_TIMEOUT.name();
        LastChangeCode code = parseCode(codeStr);
        String message = data.get("message") instanceof String s ? s : null;

        // 1. 命令执行后命中唯一候选 → 自动绑定进 ACTIVE (v2 核心变化: 不再置 READY 等用户确认)
        if (code == LastChangeCode.START_MATCH_ACTIVE) {
            ProcessCandidate winner = (ProcessCandidate) data.get("winner");
            ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
            // debug 从 config 透传 (2026-09-10) — 启动方式随 task configJson 审计
            processService.applyStartAutoBind(config.getProcessId(), matchCount, code,
                    message != null ? message : "启动命令已执行并匹配到唯一进程，已自动绑定并进入运行状态。",
                    winner, meta, config.isDebug());
            return;
        }

        // 2. 预匹配发现进程已在运行 → READY (未执行命令, 不写 main_pid, 引导确认绑定)
        if (code == LastChangeCode.START_PRE_MATCH_READY) {
            ProcessCandidate winner = (ProcessCandidate) data.get("winner");
            ProcessCandidate.Meta meta = (ProcessCandidate.Meta) data.get("meta");
            processService.applyStartResult(config.getProcessId(), matchCount,
                    ProcessBusinessState.READY, code,
                    message != null ? message : "启动前已发现进程在运行，未执行启动命令，请确认后绑定。",
                    winner, meta);
            return;
        }

        // 3. 多候选 → DRAFT (特征不唯一, 需调整特征)
        if (code == LastChangeCode.START_MATCH_MULTI) {
            processService.applyStartResult(config.getProcessId(), matchCount,
                    ProcessBusinessState.DRAFT, code,
                    message != null ? message : "特征匹配到 " + matchCount
                            + " 个进程，无法确定唯一接管目标。请在「特征匹配」中调整特征后重试。", null, null);
            return;
        }

        // 4. 窗口耗尽仍无候选 → FAILED
        processService.applyStartResult(config.getProcessId(), matchCount,
                ProcessBusinessState.FAILED, code,
                message != null ? message : "启动命令已执行，但未发现匹配进程，已标记为启动失败。请检查启动命令。",
                null, null);
    }

    private static LastChangeCode parseCode(String s) {
        try {
            return LastChangeCode.valueOf(s);
        } catch (Exception e) {
            log.warn("[processStart] 未知 code: {}", s);
            return LastChangeCode.START_NO_MATCH_TIMEOUT;
        }
    }
}
