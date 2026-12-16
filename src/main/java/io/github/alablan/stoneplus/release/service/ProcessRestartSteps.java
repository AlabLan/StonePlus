package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartSupport;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleaseOutcomeMapping;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 进程重启三步公共组件 (发版重启段与独立重启域共用) —
 * 从发版 {@code RestartRowExecutor} 机械搬移的 stopPhase / startPhase / verifyPhase,
 * 参数改为原始值 (itemId / force / observeSeconds / probes / failSuffix) 消掉
 * ReleaseTask 与 RestartTask 的实体类型分叉; 逻辑零改动.
 * <p>
     * 调用方 (双执行器) 自行解析策略原值:
     * <ul>
     *     <li>force/reviveWatchSeconds — 发版走 {@code ReleaseStopPolicy}, 重启走同义 null 安全分支</li>
 *     <li>probes — 双方同为「单级显式值(&gt;0) 优先, 回退全局 verify-probe-count」</li>
 *     <li>failSuffix — verify 失败文案尾巴, 发版带「文件已落位, 可回滚 (§10)」,
 *         重启不 touching 文件传空串</li>
 * </ul>
 * 信号统一抛 {@link ReleaseRowSignals.RowFail}(ReleaseItemStage) —
 * restart 域执行器按同名映射收口 (ReleaseItemStage.name() 与 RestartItemStage 一致).
 * <p>
 * 依赖方向: restart/ → release/ (重启是发版重启段的子集), 无循环.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ProcessRestartSteps {

    private final ProcessHealthChecker healthChecker;
    private final ProcessPatternMatcher patternMatcher;
    private final IProcessManagedService processService;
    private final StonePlusProperties properties;

    public ProcessRestartSteps(ProcessHealthChecker healthChecker,
                                ProcessPatternMatcher patternMatcher,
                                IProcessManagedService processService,
                                StonePlusProperties properties) {
        this.healthChecker = healthChecker;
        this.patternMatcher = patternMatcher;
        this.processService = processService;
        this.properties = properties;
    }

    /** 纳管记录装载 (执行期复核用; 双执行器同义) */
    public ProcessManaged loadProcessById(String processId) {
        return processService.getById(processId);
    }

    // ============== 步 1 STOP ==============

    /**
     * 停止阶段 — 状态门 = STOP_CANDIDATES (仅 ACTIVE), 非 ACTIVE 跳过记 no-op;
     * 结局映射 + process 状态持久化均照单条 stop op (ProcessStopResultHandler).
     *
     * @param force          true=FORCE (直接 KILL); false=优雅
     * @param reviveWatchSeconds 生效拉起观察窗秒 (0=单轮裁决)
     */
    public ProcessManaged stopPhase(String itemId, ProcessManaged process, boolean force,
                                     int reviveWatchSeconds, LoggingSshConnection conn,
                                     ReleaseCommandLog logs) {
        if (!ProcessBatchSupport.STOP_CANDIDATES.contains(process.getBusinessState())) {
            log.info("[restart-steps] 行 STOP 跳过 (状态门): itemId={}, processId={}, state={}",
                    itemId, process.getId(), process.getBusinessState());
            return process;
        }
        StonePlusProperties.Process pc = properties.getProcess();
        long reviveWatchMs = reviveWatchSeconds * 1000L;
        ProcessStopSupport.StopTuning tuning = new ProcessStopSupport.StopTuning(
                reviveWatchMs,
                pc.getMatchPollInterval().toMillis(),
                pc.getProbeTimeout().toMillis(),
                pc.getStopGraceSec(),
                pc.getStopGraceSec() * 1000L + 15_000L,
                pc.getKillWaitSec(),
                pc.getWaitPollMs().toMillis());
        log.info("[restart-steps] 行 STOP 策略: itemId={}, mode={}, reviveWatchMs={}",
                itemId, force ? "FORCE" : "GRACEFUL", reviveWatchMs);
        ProcessStopSupport.StopOutcome outcome =
                ProcessStopSupport.run(conn, process, healthChecker, force, tuning);

        ReleaseOutcomeMapping.Failure failure = ReleaseOutcomeMapping.stop(outcome);
        switch (outcome.status()) {
            case STOPPED, ALREADY_DEAD -> {
                return processService.applyStopResult(process.getId(), outcome.code(), outcome.message());
            }
            case ALIVE -> {
                processService.applyStopFailure(process.getId(), LastChangeCode.STOP_TIMEOUT,
                        "停止失败：" + (outcome.message() != null ? outcome.message() : "进程仍存活"));
            }
            default -> {
                processService.applyStopVerifiedFailed(process.getId(), outcome.matchCount(), outcome.code(),
                        outcome.message(), outcome.newPid(), outcome.winner(), outcome.meta());
            }
        }
        throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP, failure.category(), failure.message());
    }

    // ============== 步 2 START ==============

    /**
     * 启动阶段 — 状态门 = START_CANDIDATES (DRAFT/STOPPED/FAILED/UNTRACKED);
     * 结局映射 + process 状态持久化照单条 start op (ProcessStartResultHandler.dispatch).
     */
    public ProcessManaged startPhase(String itemId, ProcessManaged process, HostIdentity identity,
                                      LoggingSshConnection conn, ReleaseCommandLog logs) {
        if (!ProcessBatchSupport.START_CANDIDATES.contains(process.getBusinessState())) {
            log.info("[restart-steps] 行 START 跳过 (状态门): itemId={}, processId={}, state={}",
                    itemId, process.getId(), process.getBusinessState());
            return process;
        }
        if (!ProcessBatchSupport.hasIncludes(process)) {
            processService.applyStartFailure(process.getId(), 0, LastChangeCode.START_EXEC_FAILED,
                    "启动失败：纳管记录无包含特征, 无法确认启动结果, 请先在特征匹配中补充");
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.START, ReleaseErrorCategory.START_FAILED,
                    "纳管记录无包含特征, 无法确认启动结果");
        }
        StonePlusProperties.Process pc = properties.getProcess();
        TaskResult r = ProcessStartSupport.run(identity, conn, process, patternMatcher,
                pc.getMatchWindow().toMillis(), pc.getMatchPollInterval().toMillis(),
                pc.getExecStartTimeout().toMillis(), false);
        ReleaseOutcomeMapping.Failure failure = ReleaseOutcomeMapping.start(r);
        if (failure == null) {
            // START_MATCH_ACTIVE → 自动绑定 ACTIVE (照单条 start op, v2 语义)
            int matchCount = r.data("matchCount", 0);
            String message = r.data("message");
            ProcessCandidate winner = r.data("winner");
            ProcessCandidate.Meta meta = r.data("meta");
            return processService.applyStartAutoBind(process.getId(), matchCount,
                    LastChangeCode.START_MATCH_ACTIVE,
                    message != null ? message : "启动命令已执行并匹配到唯一进程, 已自动绑定并进入运行状态。",
                    winner, meta, false);
        }
        // 失败分派 — 照 ProcessStartResultHandler.dispatch 的四分支
        int matchCount = r.data("matchCount", 0);
        String message = r.data("message");
        if (!r.success()) {
            processService.applyStartFailure(process.getId(), 0, LastChangeCode.START_EXEC_FAILED,
                    "启动失败：" + (r.failureReason() != null ? r.failureReason() : "未知原因"));
        } else {
            String code = r.data("code");
            if (LastChangeCode.START_PRE_MATCH_READY.name().equals(code)) {
                processService.applyStartResult(process.getId(), matchCount, ProcessBusinessState.READY,
                        LastChangeCode.START_PRE_MATCH_READY,
                        message != null ? message : "启动前已发现进程在运行, 未执行启动命令, 请确认后绑定。",
                        r.data("winner"), r.data("meta"));
            } else if (LastChangeCode.START_MATCH_MULTI.name().equals(code)) {
                processService.applyStartResult(process.getId(), matchCount, ProcessBusinessState.DRAFT,
                        LastChangeCode.START_MATCH_MULTI,
                        message != null ? message : "特征匹配到多个进程, 无法确定唯一接管目标。", null, null);
            } else {
                processService.applyStartResult(process.getId(), matchCount, ProcessBusinessState.FAILED,
                        LastChangeCode.START_NO_MATCH_TIMEOUT,
                        message != null ? message : "启动命令已执行, 但未发现匹配进程, 已标记为启动失败。", null, null);
            }
        }
        throw new ReleaseRowSignals.RowFail(ReleaseItemStage.START, failure.category(), failure.message());
    }

    // ============== 步 3 VERIFY ==============

    /**
     * 探活验证 — probe ×probes (间隔 match-poll-interval), 全 ALIVE → SUCCESS.
     *
     * @param probes     探活次数 (调用方解析: 单级显式值优先, 回退全局)
     * @param failSuffix 探活失败文案尾巴 (发版带回滚提示, 重启传空串)
     */
    public void verifyPhase(String itemId, ProcessManaged process, LoggingSshConnection conn,
                             ReleaseCommandLog logs, int sshDrained, int probes, String failSuffix) {
        long pollMs = properties.getProcess().getMatchPollInterval().toMillis();
        ProcessManaged fresh = processService.getById(process.getId());
        int consumed = sshDrained;
        for (int i = 0; i < probes; i++) {
            if (i > 0) {
                sleepQuietly(pollMs);
            }
            ProcessHealthChecker.HealthCheckOutcome out;
            try {
                out = healthChecker.probe(conn, fresh);
            } catch (Exception e) {
                drainSshRecords(conn, consumed, logs);
                throw new ReleaseRowSignals.RowFail(ReleaseItemStage.VERIFY,
                        ReleaseErrorCategory.VERIFY_FAILED, "探活验证异常: " + rootMessage(e));
            }
            consumed = drainSshRecords(conn, consumed, logs);
            if (out.status() != ProcessHealthChecker.HealthStatus.ALIVE) {
                throw new ReleaseRowSignals.RowFail(ReleaseItemStage.VERIFY,
                        ReleaseErrorCategory.VERIFY_FAILED,
                        "探活验证未通过 (" + out.status() + "): " + out.message() + failSuffix);
            }
        }
    }

    // ============== 内部小工具 ==============

    /** LoggingSshConnection 记录汇入命令日志 (offset 追加 — drainRecords 不清空, 全量返回) */
    private int drainSshRecords(LoggingSshConnection conn, int consumed, ReleaseCommandLog logs) {
        List<CommandRecord> records = conn.drainRecords();
        for (int i = consumed; i < records.size(); i++) {
            CommandRecord r = records.get(i);
            logs.add(ReleaseItemStage.VERIFY.name(), r.cmd(), r.exit(), r.stdout(), r.stderr(), r.ms(),
                    ReleaseCommandLog.SOURCE_PLATFORM);
        }
        return records.size();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String rootMessage(Throwable e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }
}
