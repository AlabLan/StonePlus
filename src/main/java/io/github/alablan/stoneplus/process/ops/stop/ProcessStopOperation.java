package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopOutcome;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport.StopTuning;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 进程纳管 stop op.
 * <p>
 * 改造 v4 (2026-10-26): 停止阶段逻辑 (探测 → 信号 → JVM 等死轮询/升级 → 死后观察)
 * 抽到 {@link ProcessStopSupport}, 与 restart op 共用同一实现 — 本类只做
 * 「业务态防御校验 + 调参装配 + StopOutcome → TaskResult 映射」.
 * <p>
 * <h2>与 v3 的行为差异</h2>
 * <ul>
 *     <li>远端 mega chain (TERM + 30s while 轮询 + 僵尸守卫 + 升级 KILL 一条字符串)
 *     拆为 JVM 驱动的小命令循环 — 控制流/超时/轨迹全部 Java 侧, 每一步独立可观测;
 *     僵尸检查复用 {@code ProcessHealthChecker.isAlive} 单份实现.</li>
 *     <li>死后多轮观察 (do-while 首轮必跑) 行为不变.</li>
 *     <li>所有超时/宽限/窗口来自 {@code stone-plus.process.*} 配置.</li>
 * </ul>
 * <p>
 * <h2>结局映射 (与 v3 落库语义保持一致)</h2>
 * <ul>
 *     <li>ALREADY_DEAD / STOPPED → success + data.code (STOP_ALREADY_DEAD /
 *     STOPPED_BY_USER / STOPPED_FORCE) → applyStopResult → STOPPED</li>
 *     <li>REBIND / DRIFT_MULTI / UNVERIFIABLE → success + code=STOP_VERIFY_FAILED
 *     (保持 ACTIVE ± 换绑新 PID) → applyStopVerifiedFailed</li>
 *     <li>ALIVE → fail (reason 含"超时" → ResultHandler 落 STOP_TIMEOUT) →
 *     applyStopFailure (FAILED, 保留 main_pid)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStopOperation implements SshOperation<ProcessStopConfig, OperationSummary> {

    private final ProcessManagedMapper processMapper;
    private final ProcessStopTargetResolver targetResolver;
    private final ProcessStopResultHandler resultHandler;
    private final io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter processOpItemWriter;
    private final ProcessHealthChecker healthChecker;
    private final StonePlusProperties properties;

    @Override
    public String name() {
        return "processStop";
    }

    @Override
    public String description() {
        return "进程纳管 — 停止 (优雅/强制信号 + JVM 等死轮询 + 死后探活判定)";
    }

    @Override
    public Class<ProcessStopConfig> configType() {
        return ProcessStopConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessStopTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessStopConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessStopConfig> itemWriter() {
        // 三个 process op 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessStopConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessStopConfig config) {
        ProcessManaged process = processMapper.selectById(config.getProcessId());
        if (process == null) {
            throw new IllegalStateException("process_managed 不存在: " + config.getProcessId());
        }
        // 观察窗选项 (2026-09-04): null=配置缺省 (20s) / 0=单轮裁决 / 1-120=自定义;
        // Controller 已校验 0-120 (30_085), 这里只做换算
        var pc = properties.getProcess();
        Integer reviveWatchSeconds = config.getReviveWatchSeconds();
        long reviveWatchMs = (reviveWatchSeconds == null
                ? pc.getStopReviveWatchSeconds() : reviveWatchSeconds) * 1000L;
        int graceSec = pc.getStopGraceSec();
        StopTuning tuning = new StopTuning(
                reviveWatchMs,
                pc.getMatchPollInterval().toMillis(),
                pc.getProbeTimeout().toMillis(),
                graceSec,
                graceSec * 1000L + 15_000L,
                pc.getKillWaitSec(),
                pc.getWaitPollMs().toMillis());
        return new ProcessStopTask(identity, process,
                Boolean.TRUE.equals(config.getForce()), healthChecker, tuning);
    }

    /**
     * ProcessStop 单台任务 — 业务态校验 + 委托 {@link ProcessStopSupport} + 结局映射.
     * <p>
     * 异常由外层 {@link AbstractSshTask#execute} 兜底.
     */
    static class ProcessStopTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final ProcessManaged process;
        private final boolean force;
        private final ProcessHealthChecker healthChecker;
        /** 停止调参 (拉起观察窗/轮询间隔/探测超时/宽限/脚本超时/KILL 等死) */
        private final StopTuning tuning;

        /** 测试用: 注入 reviveWatchMs/pollMs 缩短观察窗口; graceSec=1, killWaitSec=0 (免等死烧时) */
        ProcessStopTask(HostIdentity identity, ProcessManaged process, boolean force,
                        ProcessHealthChecker healthChecker, long reviveWatchMs, long pollMs) {
            this(identity, process, force, healthChecker,
                    new StopTuning(reviveWatchMs, pollMs, 5_000L, 1, 45_000L, 0, 50L));
        }

        ProcessStopTask(HostIdentity identity, ProcessManaged process, boolean force,
                        ProcessHealthChecker healthChecker, StopTuning tuning) {
            this.identity = identity;
            this.process = process;
            this.force = force;
            this.healthChecker = healthChecker;
            this.tuning = tuning;
        }

        @Override
        public HostIdentity identity() {
            return identity;
        }

        @Override
        public String targetId() {
            return process.getId();
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // 1. 业务态校验 (防御性: ACTIVE 才允许 stop)
            if (process.getBusinessState() != ProcessBusinessState.ACTIVE) {
                return TaskResult.fail(identity,
                        "当前状态为 " + process.getBusinessState() + "，不允许停止。",
                        FailureCategory.UNKNOWN, process.getId());
            }

            // 2. 委托共享停止阶段 (探测 → 信号/脚本 → 等死/升级 → 死后观察)
            StopOutcome so = ProcessStopSupport.run(connection, process, healthChecker, force, tuning);
            log.info("[processStop] {} 结局: {} ({})", process.getId(), so.status(), so.code());
            return mapOutcome(so);
        }

        /** StopOutcome → TaskResult (data 键与 v3 保持一致: code/pid/matchCount/newPid/winner/meta/message) */
        private TaskResult mapOutcome(StopOutcome so) {
            return switch (so.status()) {
                case ALREADY_DEAD, STOPPED -> successResult(so.code(), so.message(), so.pid());
                case ALIVE -> TaskResult.fail(identity, so.message(),
                        FailureCategory.COMMAND_FAILED, process.getId());
                case REBIND, DRIFT_MULTI, UNVERIFIABLE -> verifyFailedResult(so);
            };
        }

        private TaskResult successResult(LastChangeCode code, String msg, Integer pid) {
            Map<String, Object> data = new HashMap<>();
            data.put("code", code.name());
            if (pid != null) data.put("pid", pid);
            // 变更详情文案必须随 data 下发 (ResultHandler 优先取 data.message,
            // 否则用户只会看到裸 code 如 "停止成功: STOPPED_BY_USER")
            if (msg != null) data.put("message", msg);
            return TaskResult.success(identity, data, process.getId());
        }

        /** STOP_VERIFY_FAILED 结果 — 保持 ACTIVE + 告警; 候选唯一时带出新 PID + /proc 身份 (换绑重建身份) */
        private TaskResult verifyFailedResult(StopOutcome so) {
            Map<String, Object> data = new HashMap<>();
            data.put("code", LastChangeCode.STOP_VERIFY_FAILED.name());
            data.put("pid", so.pid());
            data.put("matchCount", so.matchCount());
            if (so.newPid() != null) data.put("newPid", so.newPid());
            if (so.winner() != null) data.put("winner", so.winner());
            if (so.meta() != null) data.put("meta", so.meta());
            data.put("message", so.message());
            log.warn("[processStop] 停止后验证失败: processId={} {}", process.getId(), so.message());
            return TaskResult.success(identity, data, process.getId());
        }
    }
}
