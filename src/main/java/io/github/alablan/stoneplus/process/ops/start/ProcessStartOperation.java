package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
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

/**
 * 进程纳管 start op.
 * <p>
 * 改造 v3 (2026-09-01): start 阶段逻辑 (预匹配 + exec + 多轮轮询) 已抽到 {@link ProcessStartSupport},
 * 与 restart op 共用 — 本类只做「业务态防御校验 + 委托」.
 * <p>
 * 流程 (详见 {@link ProcessStartSupport}):
 * <ol>
 *     <li>业务态防御校验 (DRAFT/STOPPED/FAILED/UNTRACKED 允许; ACTIVE/READY 拒绝)</li>
 *     <li>委托 {@link ProcessStartSupport#run}: 预匹配短路 (候选=1→READY 未执行命令 / N→DRAFT) →
 *     exec_start → 多轮轮询 (2s × 20s 窗口, 命中候选=1 → 自动绑定 → ACTIVE)</li>
 * </ol>
 *
 * <h2>候选=1 的两种语义 (v3)</h2>
 * <ul>
 *     <li>启动命令<strong>已执行</strong>后轮询命中 → {@code START_MATCH_ACTIVE} +
 *     {@code applyStartAutoBind} 直接写 main_pid + ACTIVE — 进程是我们亲手拉起的, 无需用户再确认</li>
 *     <li>启动前<strong>预匹配</strong>发现进程已在运行 (未执行命令) → {@code START_PRE_MATCH_READY} +
 *     READY (不写 main_pid) — 变更原因/详情提示「未执行启动命令, 引导进特征匹配确认 PID 后绑定」</li>
 * </ul>
 *
 * <h2>与 stop v3 对称</h2>
 * stop: 命令链 → 死后多轮 probe 观察 (2s × 20s 窗口); start: 预匹配 → 启动命令 → 多轮 match 观察
 * (2s × 20s 窗口). 两者都是「命令执行 + 自包含多轮确认」, 不依赖外部探活/定时任务兜底.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStartOperation implements SshOperation<ProcessStartConfig, OperationSummary> {

    private final ProcessManagedMapper processMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessStartTargetResolver targetResolver;
    private final ProcessStartResultHandler resultHandler;
    private final io.github.alablan.stoneplus.process.ops.ProcessOpItemWriter processOpItemWriter;
    private final io.github.alablan.stoneplus.config.StonePlusProperties properties;

    @Override
    public String name() {
        return "processStart";
    }

    @Override
    public String description() {
        return "进程纳管 — 启动 (预匹配 + exec_start + 多轮轮询特征匹配 → 状态变更)";
    }

    @Override
    public Class<ProcessStartConfig> configType() {
        return ProcessStartConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public ProcessStartTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ProcessStartConfig> resultHandler() {
        return resultHandler;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TaskItemWriter<ProcessStartConfig> itemWriter() {
        // 三个 process op 共用 ProcessOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<ProcessStartConfig>) (TaskItemWriter<?>) processOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ProcessStartConfig config) {
        ProcessManaged process = processMapper.selectById(config.getProcessId());
        if (process == null) {
            throw new IllegalStateException("process_managed 不存在: " + config.getProcessId());
        }
        HostAccount account = accountMapper.selectById(process.getAccountId());
        var pc = properties.getProcess();
        return new ProcessStartTask(identity, process, patternMatcher, config.isDebug(),
                pc.getMatchWindow().toMillis(), pc.getMatchPollInterval().toMillis(),
                pc.getExecStartTimeout().toMillis());
    }

    /**
     * ProcessStart 单台任务 — 业务态防御校验 + 委托 {@link ProcessStartSupport}.
     * <p>
     * 异常由外层 {@link AbstractSshTask#execute} 兜底.
     */
    static class ProcessStartTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final ProcessManaged process;
        private final ProcessPatternMatcher patternMatcher;
        /** 启动后特征匹配轮询总窗口 (ms) */
        private final long windowMs;
        /** 启动后特征匹配轮询间隔 (ms) */
        private final long pollMs;
        /** exec_start 单条命令超时 (ms) — 配置透传, 观察兜底的前置预算 */
        private final long execStartTimeoutMs;
        /** 调试启动模式 (config 透传) — true 时 stdout/stderr 重定向到部署目录调试日志 */
        private final boolean debugStart;

        ProcessStartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher) {
            this(identity, process, patternMatcher, false);
        }

        /** 测试用: 可注入 windowMs/pollMs 缩短轮询窗口, 避免单测/IT 烧满 20s */
        ProcessStartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                         long windowMs, long pollMs) {
            this(identity, process, patternMatcher, windowMs, pollMs, false);
        }

        ProcessStartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                         boolean debugStart) {
            this(identity, process, patternMatcher,
                    ProcessStartSupport.MATCH_WINDOW_MS, ProcessStartSupport.MATCH_POLL_MS, debugStart);
        }

        /** 测试用: 窗口 + 调试模式 */
        ProcessStartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                         long windowMs, long pollMs, boolean debugStart) {
            this(identity, process, patternMatcher, debugStart,
                    windowMs, pollMs, ProcessStartSupport.EXEC_START_TIMEOUT_MS);
        }

        /** 全参构造 (生产路径) — 三项预算全部来自 stone-plus.process.* 配置 */
        ProcessStartTask(HostIdentity identity, ProcessManaged process, ProcessPatternMatcher patternMatcher,
                         boolean debugStart, long windowMs, long pollMs, long execStartTimeoutMs) {
            this.identity = identity;
            this.process = process;
            this.patternMatcher = patternMatcher;
            this.windowMs = windowMs;
            this.pollMs = pollMs;
            this.execStartTimeoutMs = execStartTimeoutMs;
            this.debugStart = debugStart;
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
            // 业务态防御校验 (DRAFT / STOPPED / FAILED / UNTRACKED 允许 start; ACTIVE / READY 拒绝)
            //    UNTRACKED (追踪丢失) 转移与 DRAFT 一致 — 允许 start 重新拉起
            // 注: Resolver 已经查过 process, 此处不重查; Controller 提交入口已做路由
            // (READY → restart), 这里主要是防御性 — Task 异步执行, 业务态可能在提交后被并发修改.
            ProcessBusinessState state = process.getBusinessState();
            if (state != ProcessBusinessState.DRAFT
                    && state != ProcessBusinessState.STOPPED
                    && state != ProcessBusinessState.FAILED
                    && state != ProcessBusinessState.UNTRACKED) {
                // ACTIVE / READY 都拒绝 — 业务态非法
                return TaskResult.fail(identity,
                        "当前状态为 " + state + "，不允许重复启动。",
                        FailureCategory.UNKNOWN, process.getId());
            }

            // 委托共享 start 阶段 (预匹配 + exec + 多轮轮询), 与 restart op 行为一致
            return ProcessStartSupport.run(identity, connection, process, patternMatcher,
                    windowMs, pollMs, execStartTimeoutMs, debugStart);
        }
    }
}
