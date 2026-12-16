package io.github.alablan.stoneplus.ssh.core;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * SSH 任务执行管道 - Template Method.
 * <p>
 * 固化流程: 校验 config type → 解析目标 → 并行执行 → 收集结果 → 汇总.
 * 并发与超时由 Spring 管理的 {@code sshExecutor} + Pipeline Semaphore 共同承担, 设计考量:
 * <ul>
 *     <li>Semaphore 容量 = sshExecutor 队列容量, 阻断 {@code supplyAsync} 触发
 *         {@code CallerRunsPolicy}, 让上层线程 (taskWorker / Tomcat HTTP) 不被拖去同步跑 SSH.</li>
 *     <li>{@code runSingle} 入口统一记录开始时间, 成功 / 失败两条路径都用
 *         {@code new TaskOutcome(result, start, Instant.now())} 包装, 避免不同路径产生口径不一的 elapsed.</li>
 *     <li>入口处 {@code op.configType().isInstance(config)} 校验类型, 不匹配立即抛
 *         {@link IllegalArgumentException}, 防止延迟到 Jackson 反序列化才报错.</li>
 *     <li>单主机失败由 {@link AbstractSshTask#execute} 捕获, 不影响同批其他目标.</li>
 * </ul>
 * <p>
 * <b>接口对称性</b>: 入参是 {@link SshOperation} bean, op 在 SSH 框架内部是一等公民;
 * 持久化层 ({@code task.op_name} 列与反查 API) 以字符串形式表达, 这是持久化契约.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class SshTaskPipeline {

    private final CredentialProvider credentialProvider;
    private final ThreadPoolTaskExecutor executor;
    /** 配置的 JSch 建连超时 (ms), 预检第 2 次尝试与其对齐 */
    private final long connectTimeoutMs;

    /**
     * Pipeline 级反压信号量.
     * <p>
     * permit 数 = sshExecutor 队列容量, 保证 acquire 后 supplyAsync 永不触发
     * CallerRunsPolicy. acquireUninterruptibly 阻塞当前线程 (taskWorker 或 HTTP 线程),
     * 让 sshExecutor 自然消化任务后归还 permit.
     * <p>
     * 与 {@link io.github.alablan.stoneplus.task.worker.GenericTaskWorker} 的 Worker 级
     * 反压互补: Worker 防"多 task 排队" (task 粒度), Semaphore 防"单 task 海量 target"
     * (target 粒度).
     */
    private final Semaphore sshPermits;

    /**
     * TCP 预检超时 (两段式). 第 1 次 3s 快速淘汰明确死亡的主机; 第 2 次对齐 JSch 建连超时
     * ({@code stone-plus.ssh.connect-timeout}) — 保证探测绝不比 SSH 路径先放弃,
     * 消除"慢建连主机 (3s~10s) 被预检误判不可达"的假阴性: 若 SSH connect 能在 10s 内成功,
     * 探测第 2 次同样给到 10s, 结论永远一致.
     */
    private static final int PRECHECK_FAST_TIMEOUT_MS = 3_000;
    /** 预检两次尝试之间的间隔 */
    private static final long PRECHECK_RETRY_GAP_MS = 200;

    /** 预检去重键 — 传输层可达性是 (ip, port) 的属性, 与 user 无关 */
    private record HostProbeKey(String ip, int port) {}

    public SshTaskPipeline(CredentialProvider credentialProvider,
                           @Qualifier("sshExecutor") ThreadPoolTaskExecutor executor,
                           StonePlusProperties properties) {
        this.credentialProvider = credentialProvider;
        this.executor = executor;
        this.connectTimeoutMs = properties.getSsh().getConnectTimeout().toMillis();
        this.sshPermits = new Semaphore(executor.getQueueCapacity());
        // 启动期把配置的建连超时写给 JschSshConnection (static 写一次, 见其字段注释) —
        // process / systemd / file 等非 Pipeline 创建路径也统一生效
        JschSshConnection.setConnectTimeoutMs(connectTimeoutMs);
        // 卡死取证开关 (static 写一次, 与 connectTimeoutMs 同模式);
        // 生产日志吵可 --stone-plus.ssh.stuck-dump-enabled=false 降级
        StuckThreadDiagnostics.setEnabled(properties.getSsh().isStuckDumpEnabled());
        log.info("[Pipeline] SSH 反压 Semaphore 初始化: permits={}, connectTimeout={}ms",
                executor.getQueueCapacity(), connectTimeoutMs);
    }

    /**
     * 执行一次 op.
     * <p>
     * 入参是 op bean: SSH 框架层 (Pipeline) 全程把 op 视为一等公民,
     * 不在内部把它降级成字符串再查回 bean.
     *
     * @param op     op 实现 (e.g. {@code CheckSshOperation} bean)
     * @param config op 的 config (必须匹配 {@code op.configType()})
     * @param ctx    操作上下文 (operator / traceId / timeout / ...)
     * @return 汇总结果 {@link OperationSummary}
     * @throws IllegalArgumentException config 类型不匹配 op 时早抛
     */
    public <C extends SshOperationConfig, R extends OperationSummary> R execute(
            SshOperation<C, R> op, C config, OperationContext context) {
        // config type 早校验: 类型不匹配 (含 null) 立刻抛 IllegalArgumentException,
        // 让"传错 config"在 Pipeline 入口就被发现, 而不是 Worker 跑到一半才炸.
        // 注: null 检查必须在 isInstance 之前 — Class.isInstance(null) 返 false 没错,
        // 但错误消息里调 config.getClass() 会 NPE, 必须先 short-circuit.
        if (config == null || !op.configType().isInstance(config)) {
            throw new IllegalArgumentException(
                    "config type mismatch: op=" + op.name()
                            + " expected=" + op.configType().getName()
                            + " actual=" + (config == null ? "null" : config.getClass().getName()));
        }

        Instant start = Instant.now();
        log.info("[{}] 开始执行, context={}", op.name(), context);

        // 1. 解析目标 (走 TargetResolver SPI 批量签名 resolveTargets)
        List<ResolvedTarget> targets = op.targetResolver().resolveTargets(config);
        if (targets.isEmpty()) {
            log.warn("[{}] 没有目标主机, 跳过执行", op.name());
            R summary = op.aggregate(List.of(), config, context);
            fillSummaryMeta(summary, context, start);
            return summary;
        }
        log.info("[{}] 解析到 {} 个目标", op.name(), targets.size());

        // 结果分发缓冲 (2026-11-19): 并行 op 把 outcome 攒到这里, 汇总前一次性交给
        // ResultHandler.dispatch 并行写库; 非并行 op 保持 null → 逐条完成即写, 行为不变.
        // 预检分支与 collectResults 的所有 dispatch 都经过本缓冲, 守卫逻辑只在 dispatchResult 一处.
        ResultHandler<C> resultHandler = op.resultHandler();
        List<TaskOutcome> dispatchBatch = (op.parallelResultDispatch() && resultHandler != null)
                ? new ArrayList<>() : null;

        // 1.5 TCP 预检 (opt-in, 两阶段校验): 对去重后的 (ip, port) 做裸 TCP 探测,
        // 不可达主机的目标不提交 SSH 任务, 直接快速失败 (省掉每目标 10s 的 JSch 连接超时).
        // 传输层可达性是主机属性而非账号属性, 同主机所有目标共享同一预检结论.
        // 预检目标照常走 failOutcome → dispatchResult → ResultHandler 写 last_check_* FAILED
        // + 网络分类 (与"SSH 连接超时写 FAILED"行为一致, 只是结论提前到 3s 得出).
        List<TaskOutcome> precheckOutcomes = List.of();
        List<ResolvedTarget> survivors = targets;
        if (op.tcpPrecheck()) {
            long precheckStart = System.currentTimeMillis();
            survivors = new ArrayList<>(targets.size());
            precheckOutcomes = new ArrayList<>();
            Map<HostProbeKey, FailureCategory> unreachable = precheckHosts(op, targets);
            for (ResolvedTarget target : targets) {
                FailureCategory cat = unreachable.get(
                        new HostProbeKey(target.identity().ip(), target.identity().port()));
                if (cat == null) {
                    survivors.add(target);
                } else {
                    SshTask task = op.createTask(target, config);
                    precheckOutcomes.add(failOutcome(
                            "TCP 预检失败(" + cat + "): " + target.identity().ip()
                                    + ":" + target.identity().port() + " 不可达",
                            cat, task, op, config, dispatchBatch));
                }
            }
            log.info("[{}] TCP 预检完成: {} 台主机中 {} 台不可达, {} 个目标快速失败, {} 个进入 SSH 校验, 耗时 {}ms",
                    op.name(), unreachable.size() + countReachableHosts(targets, unreachable),
                    unreachable.size(), precheckOutcomes.size(), survivors.size(),
                    System.currentTimeMillis() - precheckStart);
        }

        // 1.6 按主机轮转重排提交顺序 (op.interleaveByHost(), 默认所有 op 启用).
        // 独立于 TCP 预检: 探活等不启用预检的 op 同样需要打散同主机目标, 避开
        // 目标 sshd MaxStartups (10:30:100 未认证窗口) 的随机断连假失败.
        // 位置必须在预检之后 (对 survivors 而非全量 targets 重排)、提交循环之前.
        // 对单目标 op (每主机仅一个目标) 行为完全不变.
        if (op.interleaveByHost()) {
            survivors = interleaveByHost(survivors);
        }

        // 2. 并行执行 (并发上限由 sshExecutor 队列控制; Semaphore 防 CallerRunsPolicy)
        List<CompletableFuture<TaskOutcome>> futures = new ArrayList<>(survivors.size());
        // 2026-09-08: 保存 task 并行列表, 与 futures 同序同长, 供 collectResults 的
        // 超时/取消/异常分支 failOutcome 透传 task.identity()+targetId() — 让超时纳管
        // 也能走 ResultHandler.onFailure 落失败标记 + ItemWriter 写 fail item (旧实现
        // failOutcome 产 identity=null outcome 被 dispatchResult 双层守卫静默跳过, 批量
        // 探活里超时的纳管完全无记录, 用户在任务详情页和纳管详情页都看不到).
        List<SshTask> tasks = new ArrayList<>(survivors.size());
        for (ResolvedTarget target : survivors) {
            // 反压: sshExecutor 队列满时阻塞当前线程, 不触发 CallerRunsPolicy
            sshPermits.acquireUninterruptibly();
            try {
                SshTask task = op.createTask(target, config);
                tasks.add(task);
                futures.add(CompletableFuture
                        .supplyAsync(() -> runSingle(task, context), executor)
                        // 不管成败, future 完成时归还 permit (runSingle 内部异常已捕获)
                        .whenComplete((r, e) -> sshPermits.release()));
            } catch (RuntimeException | Error ex) {
                // CompletableFuture 构造异常时归还 permit, 避免泄漏
                sshPermits.release();
                throw ex;
            }
        }

        // 3. 收集结果 (含全局超时) — 逐条 dispatchResult, 并行 op 则攒进 dispatchBatch
        List<TaskOutcome> outcomes = collectResults(futures, tasks, context.timeout(), op.name(), op, config,
                dispatchBatch);

        // 预检快速失败的目标排在前面合并 (与 SSH 阶段 outcome 一同进汇总和 item 落库)
        if (!precheckOutcomes.isEmpty()) {
            List<TaskOutcome> merged = new ArrayList<>(precheckOutcomes.size() + outcomes.size());
            merged.addAll(precheckOutcomes);
            merged.addAll(outcomes);
            outcomes = merged;
        }

        // 3.5 并行结果分发 (2026-11-19): 汇总前一次性交给 handler.dispatch —
        // 所有 outcome (含预检) 已收齐, handler 内部并行写库并 join 等待全部完成,
        // 保证紧随其后的 ItemWriter 能读到最新业务态 (compact 判定依赖).
        if (dispatchBatch != null) {
            resultHandler.dispatch(dispatchBatch, config);
        }

        // 4. 汇总
        R summary = op.aggregate(outcomes, config, context);
        fillSummaryMeta(summary, context, start);
        // 单独统计 outcome 无 identity 的条目 (collectResults 的 future 超时/取消/异常分支产物),
        // 跟"真 SSH 失败"区分开, 避免失败数虚高误导运维
        long skipped = summary.getTaskResults().stream()
                .map(TaskOutcome::result)
                .filter(r -> r.identity() == null)
                .count();
        log.info("[{}] 执行完成: 成功={}, 失败={}, 跳过={}, 耗时={}ms",
                op.name(),
                summary.successCount(),
                summary.failedCount(),
                skipped,
                summary.totalElapsed().toMillis());
        return summary;
    }

    /**
     * 执行单个 task 并返回 {@link TaskOutcome} (含 timing).
     * <p>
     * <b>凭据降级分流 (2026-09-11)</b>: task 未实现 {@link CredentialFallbackTask} 或备用链为空时
     * 走单尝试 (fast-path, 行为与提取 {@link #runSingleAttempt} 前逐字等价); 实现者走尝试链 —
     * 主身份失败后 (网络/超时类除外) 逐个以备用身份重试, 首个成功即停, 全部失败聚合原因.
     * <p>
     * <b>统一计时</b>: 入口取 {@code pipelineStart}, 出口取 {@code Instant.now()}, 成功 / 失败两条
     * 路径都包装为 {@code new TaskOutcome(result, pipelineStart, end)}, 最终写到
     * {@code task_item.elapsed_ms / started_at / finished_at} 的永远是 Pipeline 端到端总耗时
     * (尝试链的所有尝试共用同一 pipelineStart).
     */
    private TaskOutcome runSingle(SshTask task, OperationContext context) {
        Instant pipelineStart = Instant.now();
        // fast-path: 非降级 task (或无备用链) 走原逻辑
        if (!(task instanceof CredentialFallbackTask f) || f.fallbackIdentities().isEmpty()) {
            return runSingleAttempt(task, task.identity(), pipelineStart, true);
        }

        // 尝试链: 主身份 + 备用身份
        List<HostIdentity> chain = new ArrayList<>();
        chain.add(task.identity());
        chain.addAll(f.fallbackIdentities());

        List<CommandRecord> mergedLog = new ArrayList<>();
        List<String> attemptNotes = new ArrayList<>();
        FailureCategory lastCat = FailureCategory.UNKNOWN;
        for (int i = 0; i < chain.size(); i++) {
            HostIdentity loginAs = chain.get(i);
            boolean primary = i == 0;
            TaskOutcome attempt = runSingleAttempt(task, loginAs, pipelineStart, primary);
            if (attempt.result().success()) {
                if (primary) {
                    return attempt;  // 主尝试成功: 零额外开销, 原样返回
                }
                // 备用身份成功: 合并此前失败尝试的 commandLog, 审计完整呈现全部尝试
                mergedLog.addAll(attempt.commandLog());
                return new TaskOutcome(attempt.result(), attempt.startTime(), attempt.endTime(), mergedLog);
            }
            mergedLog.addAll(attempt.commandLog());
            String note = loginAs + ": " + summarizeAttemptFailure(attempt.result());
            attemptNotes.add(note);
            FailureCategory cat = attempt.result().category().orElse(FailureCategory.UNKNOWN);
            if (isChainAbortCategory(cat)) {
                // 中止整链: 传输层是主机属性 (建连失败/卡死), 换账号无意义
                String reason = capAggregatedReason("尝试 " + (i + 1) + "/" + chain.size()
                        + " 个账号后中止 (" + cat + "): " + String.join("; ", attemptNotes));
                log.warn("[SSH] 凭据降级中止 ({}) cat={} -> {}", task.name(), cat, reason);
                TaskResult fail = TaskResult.fail(task.identity(), reason, cat, task.targetId());
                return new TaskOutcome(fail, pipelineStart, Instant.now(), mergedLog);
            }
            lastCat = cat;
            log.info("[SSH] 凭据降级: 尝试 {}/{} 失败 ({}): {}",
                    i + 1, chain.size(), cat, note);
        }

        // 全部失败 → 聚合原因, category 取最后一次
        String reason = capAggregatedReason("自身及全部 " + (chain.size() - 1) + " 个备用账号均失败: "
                + String.join("; ", attemptNotes));
        log.warn("[SSH] 凭据降级全链失败 ({}) -> {}", task.name(), reason);
        TaskResult fail = TaskResult.fail(task.identity(), reason, lastCat, task.targetId());
        return new TaskOutcome(fail, pipelineStart, Instant.now(), mergedLog);
    }

    /**
     * 尝试链中止类别 — 换账号<b>无意义</b>, 直接停链.
     * <p>
     * 前三个是主机/传输层问题 (建连失败 / 卡死), 换账号确实救不了.
     * <p>
     * {@link FailureCategory#STATE_UNKNOWN} (2026-09-17 加入): 它是"命令报成功, 但拿不出成功的证据"
     * —— 唯一产者 changePassword 的 L1 证据链 (chpasswd exit 0 但 /etc/shadow 指纹未变化).
     * 此时<b>再换一个 executor 重跑同一条 chpasswd 也是白跑</b>: 写入动作本身已经"成功"过一次了,
     * 换账号不会让指纹变得可验证, 只会把同一套命令再执行 3 遍 (每遍 15s+) —— 而且最终失败原因会被
     * 聚合成"自身及全部 3 个备用账号均失败", 与事实 (第一个账号就"改成功了"只是无法验证) 相反,
     * 把用户的排查方向直接带偏. 正确处置是停链 + 把矛盾态如实上报, 由人工核实现状.
     */
    private static boolean isChainAbortCategory(FailureCategory cat) {
        return cat == FailureCategory.NETWORK_ERROR
                || cat == FailureCategory.CONNECT_TIMEOUT
                || cat == FailureCategory.COMMAND_TIMEOUT
                || cat == FailureCategory.STATE_UNKNOWN;
    }

    /**
     * 单条尝试失败原因摘要 (聚合进 chain 失败原因, 避免超长).
     * cap 90: 4 条尝试 × (identity ~25 + 90) + 前缀 < 500 — 适配下游
     * {@code host_account_check_log.message} / {@code reset_expiry_log.message} 的 varchar(500).
     * 完整 stderr 细节在 commandLog (合并审计) 里保留, 此处只留要点.
     */
    private static String summarizeAttemptFailure(TaskResult r) {
        String reason = r.failureReason();
        if (reason == null || reason.isBlank()) return "未知原因";
        reason = reason.replaceAll("\\s+", " ").trim();
        return reason.length() > 90 ? reason.substring(0, 90) + "..." : reason;
    }

    /**
     * 聚合失败原因总长兜底截断 — 下游 message 列为 varchar(500), MySQL 严格模式超长会
     * 抛 "Data too long" 且被 ResultHandler catch 吞掉 (审计静默丢失), 这里硬保 480.
     */
    private static String capAggregatedReason(String reason) {
        if (reason.length() <= 480) return reason;
        return reason.substring(0, 480) + "...(已截断, 完整原因见命令审计日志)";
    }

    /**
     * 单次尝试: 以 {@code loginAs} 取密码建连并执行 task.
     * <p>
     * 原 {@code runSingle} 主体原样提取, 仅两处参数化:
     * <ul>
     *   <li>建连身份: 主尝试为 {@code task.identity()}, 降级尝试为候选身份 —
     *       密码一律经 {@link CredentialProvider} 按 loginAs 现取</li>
     *   <li>执行入口: 主尝试调 {@code task.execute(conn)} (行为逐字不动, 现有单测兼容);
     *       实现了 {@link CredentialFallbackTask} 的降级尝试调 {@code executeAs(conn, loginAs, password)}</li>
     * </ul>
     * {@code primary} 仅控制日志级别: 主尝试失败维持 warn, 降级尝试失败为 info (预期内行为).
     */
    private TaskOutcome runSingleAttempt(SshTask task, HostIdentity loginAs, Instant pipelineStart, boolean primary) {
        // 取证登记: 必须在 provide() (走 DB) 之前, 否则"卡在取密码的查询"这种现场采不到.
        // 卡死线程永远走不到下面的 finally, 因此"仍在表里"本身就是卡死判据.
        StuckThreadDiagnostics.track(task);
        try {
            String password = credentialProvider.provide(loginAs);
            if (password == null) {
                TaskResult fail = TaskResult.fail(task.identity(), "无法获取主机密码: " + loginAs);
                return new TaskOutcome(fail, pipelineStart, Instant.now());
            }
            // 每次任务建一个新连接, 完成后立即关闭. 不维护连接池:
            // StonePlus 的批处理模式 (一批内每主机一次) 复用率极低, 池化徒增复杂度.
            SshConnection raw = new JschSshConnection(loginAs, password);
            LoggingSshConnection conn = new LoggingSshConnection(raw);
            try {
                TaskResult inner;
                if (!primary && task instanceof CredentialFallbackTask f) {
                    inner = f.executeAs(conn, loginAs, password);
                } else {
                    inner = task.execute(conn);
                }
                return new TaskOutcome(inner, pipelineStart, Instant.now(), conn.drainRecords());
            } finally {
                raw.close();
            }
        } catch (Exception e) {
            // AbstractSshTask 已处理过内部异常; 这里捕获的是连接建立/凭据等外围异常
            // 多行倒序深度打印, 根因在最下; 末尾 e 由 logback 渲染完整 stack trace
            if (primary) {
                log.warn("[SSH] Pipeline 外围异常 ({})\uff1a\n{}",
                        loginAs, FailureCategory.formatCauseChain(e), e);
            } else {
                log.info("[SSH] Pipeline 降级尝试失败 ({}): {}",
                        loginAs, FailureCategory.formatCauseChainCompact(e));
            }
            // cause-chain 入口, 避免 wrapper 文本遮蔽 cause 的 'Auth fail'/'Connection refused'
            FailureCategory cat = FailureCategory.classifyFromThrowable(e);
            // 单行带层号 + '->' 分隔的 cause 链, 让用户从 DB / API 一眼看出有几层 wrapper
            String chainMsg = FailureCategory.formatCauseChainCompact(e);
            // 连接失败也要保证反查能命中: 透传 task.targetId() (例如 checkSsh 的 accountId)
            TaskResult fail = TaskResult.fail(task.identity(), "Pipeline 异常: " + chainMsg, cat, task.targetId());
            return new TaskOutcome(fail, pipelineStart, Instant.now());
        } finally {
            // 取证注销: 走到这里说明本 attempt 已结束 (成功/失败/异常), 从登记表摘除.
            // 仍在表里的 = 死线那一刻还卡着的 target, 由 dumpStuck 打栈.
            StuckThreadDiagnostics.untrack(task);
        }
    }

    /**
     * TCP 预检: 对目标里去重后的每台主机并发发起裸 TCP 连接 (不走 JSch/SSH).
     * <p>
     * 两段式超时 (见 {@link #probeOnce}): 第 1 次 3s 快速淘汰, 第 2 次对齐 JSch 建连超时,
     * 重试仍失败才判不可达 — 防瞬态抖动和慢建连主机被误判, 导致整组目标被错误快速失败.
     * <p>
     * 探测任务复用 sshExecutor (短任务, 秒级结束); 返回 不可达主机 → 失败分类 映射,
     * 可达主机不在映射中. 分类: {@code SocketTimeoutException} → CONNECT_TIMEOUT,
     * 其余 IOException (refused / unknown host / no route) → NETWORK_ERROR.
     */
    private Map<HostProbeKey, FailureCategory> precheckHosts(
            SshOperation<?, ?> op, List<ResolvedTarget> targets) {
        // 按 (ip, port) 去重 — 同主机多账号只探一次
        Map<HostProbeKey, CompletableFuture<FailureCategory>> probes = new LinkedHashMap<>();
        for (ResolvedTarget target : targets) {
            HostProbeKey key = new HostProbeKey(target.identity().ip(), target.identity().port());
            probes.computeIfAbsent(key, k -> CompletableFuture.supplyAsync(
                    () -> probeOnce(k.ip(), k.port()), executor));
        }
        log.info("[{}] TCP 预检开始: {} 个目标, {} 台主机, 两段式超时 {}ms/{}ms",
                op.name(), targets.size(), probes.size(),
                PRECHECK_FAST_TIMEOUT_MS, connectTimeoutMs);

        Map<HostProbeKey, FailureCategory> unreachable = new LinkedHashMap<>();
        for (Map.Entry<HostProbeKey, CompletableFuture<FailureCategory>> e : probes.entrySet()) {
            FailureCategory cat;
            try {
                cat = e.getValue().join();
            } catch (RuntimeException rex) {
                // 预检自身异常 (非主机不可达): 按可达处理, 让 SSH 路径自己得出结论
                log.warn("[{}] TCP 预检任务异常, {} 按可达处理: {}",
                        op.name(), e.getKey(), rex.toString());
                cat = null;
            }
            if (cat != null) {
                unreachable.put(e.getKey(), cat);
            }
        }
        return unreachable;
    }

    /**
     * 单台主机 TCP 探测: 可达返回 null, 不可达返回失败分类.
     * <p>
     * 两段式: 第 1 次 {@value #PRECHECK_FAST_TIMEOUT_MS}ms 快速淘汰明确死亡的主机;
     * 第 2 次对齐 JSch 建连超时 ({@code connectTimeoutMs}) — 探测绝不比 SSH 路径先放弃,
     * 慢建连主机不会被误判 (详见字段注释).
     */
    private FailureCategory probeOnce(String ip, int port) {
        int[] attemptTimeouts = {PRECHECK_FAST_TIMEOUT_MS, (int) connectTimeoutMs};
        FailureCategory cat = FailureCategory.UNKNOWN;
        String lastMsg = null;
        for (int attempt = 0; attempt < attemptTimeouts.length; attempt++) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(ip, port), attemptTimeouts[attempt]);
                return null;  // 可达
            } catch (SocketTimeoutException e) {
                cat = FailureCategory.CONNECT_TIMEOUT;
                lastMsg = "connect timed out (" + attemptTimeouts[attempt] + "ms)";
            } catch (IOException e) {
                // ConnectException(refused) / UnknownHostException / NoRouteToHost 等一律网络错误
                cat = FailureCategory.NETWORK_ERROR;
                lastMsg = e.getMessage();
            }
            if (attempt < attemptTimeouts.length - 1) {
                try {
                    Thread.sleep(PRECHECK_RETRY_GAP_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.debug("[Pipeline] TCP 预检不可达: {}:{} cat={} msg={}", ip, port, cat, lastMsg);
        return cat;
    }

    /** 统计预检日志用的可达主机数 (纯日志可读性, 无业务语义). */
    private int countReachableHosts(List<ResolvedTarget> targets,
                                    Map<HostProbeKey, FailureCategory> unreachable) {
        long distinct = targets.stream()
                .map(t -> new HostProbeKey(t.identity().ip(), t.identity().port()))
                .distinct()
                .count();
        return (int) (distinct - unreachable.size());
    }

    /**
     * 按 (ip, port) 分组轮转重排: 保持组内相对顺序, 提交顺序在组间轮转
     * (第 1 轮每组各取第 1 个, 第 2 轮各取第 2 个...). 组数 ≥ 并发时同 IP 并发 ≈ 1;
     * 组数 < 并发时同 IP 并发 ≈ 2 (一个在跑 + 一个刚提交), 远低于 sshd MaxStartups 安全区.
     * <p>
     * 这是排序启发式而非硬性并发闸: 极端情况下 (慢主机占住线程) 同 IP 并发仍可能短暂 >2,
     * 但相比"按原始顺序整组连排"已消掉绝大多数同主机并发连接.
     * <p>
     * package-private static 供单测直接验证重排契约 (无需起 Spring / Executor).
     */
    static List<ResolvedTarget> interleaveByHost(List<ResolvedTarget> targets) {
        Map<HostProbeKey, List<ResolvedTarget>> groups = new LinkedHashMap<>();
        for (ResolvedTarget target : targets) {
            groups.computeIfAbsent(
                    new HostProbeKey(target.identity().ip(), target.identity().port()),
                    k -> new ArrayList<>()).add(target);
        }
        List<ResolvedTarget> result = new ArrayList<>(targets.size());
        List<List<ResolvedTarget>> remaining = new ArrayList<>(groups.values());
        int index = 0;
        while (!remaining.isEmpty()) {
            boolean advanced = false;
            for (var it = remaining.iterator(); it.hasNext(); ) {
                List<ResolvedTarget> group = it.next();
                if (index < group.size()) {
                    result.add(group.get(index));
                    advanced = true;
                } else {
                    it.remove();
                }
            }
            if (!advanced) break;
            index++;
        }
        return result;
    }

    private <C extends SshOperationConfig, R extends OperationSummary> List<TaskOutcome> collectResults(
            List<CompletableFuture<TaskOutcome>> futures, List<SshTask> tasks,
            java.time.Duration timeout, String opName,
            SshOperation<C, R> op, C config, List<TaskOutcome> dispatchBatch) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        List<TaskOutcome> outcomes = new ArrayList<>(futures.size());
        int total = futures.size();
        // 死线取证只打一次: 死线后的每个 target 都会走 remaining<=0 分支, 逐个打会刷屏
        boolean dumped = false;
        // 死线取证: 一旦真撞上死线, 在 cancel 任何 future 之前先把"还卡着的 target"栈打出来.
        // 位置讲究 —— 必须在 cancel 之前: cancel 只改 future 状态不改线程, 线程仍卡着,
        // 但取消后本方法的 NOT_EXECUTED 分支会把它们全标成"未开始执行", 现场更难还原.
        // 只在真打穿时取证 (剩余 > 0 分支是正常等待), 避免每轮都打.
        for (int i = 0; i < futures.size(); i++) {
            CompletableFuture<TaskOutcome> future = futures.get(i);
            SshTask task = tasks.get(i);  // 与 futures 同序同长 (execute 循环保证)
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                if (!dumped) {
                    dumped = true;
                    StuckThreadDiagnostics.dumpStuck(opName);
                }
                // 死线打穿. 2026-09-11 修正: 先查 isDone — 排在后面但早已完成的目标,
                // 其真实结果必须救回 (旧实现直接 cancel + 判"全局超时未开始", 把已完成
                // 的成功/失败结果连同 ResultHandler 写库一起丢掉, 且产生假失败污染).
                if (future.isDone() && !future.isCancelled()) {
                    // getNow: done 时立即返回结果; 若 future 异常完成则抛 CompletionException
                    // (unchecked) — runSingle 捕获一切异常正常返回, 此分支纯防御
                    try {
                        TaskOutcome o = future.getNow(null);
                        if (o != null) {
                            outcomes.add(o);
                            dispatchResult(op, config, o, dispatchBatch);
                        } else {
                            outcomes.add(failOutcome("获取结果异常: future 完成但无结果", null, task, op, config, dispatchBatch));
                        }
                    } catch (java.util.concurrent.CompletionException ce) {
                        outcomes.add(failOutcome("获取结果异常: " + ce.getCause(), null, task, op, config, dispatchBatch));
                    }
                } else {
                    // 真没轮到执行 — NOT_EXECUTED: ResultHandler 不写 last_check_* (dispatchResult
                    // 有守卫), item 表照写. 真取消见 javap 实证: 排队任务被 drain 时 AsyncSupply
                    // 检查 result!=null 直接跳过, in-flight 任务有 JSch 超时硬封顶, 无僵尸风暴.
                    future.cancel(true);
                    outcomes.add(failOutcome("全局超时, 未开始执行", FailureCategory.NOT_EXECUTED, task, op, config, dispatchBatch));
                }
                continue;
            }
            try {
                TaskOutcome o = future.get(remaining, TimeUnit.MILLISECONDS);
                outcomes.add(o);
                dispatchResult(op, config, o, dispatchBatch);
                int done = i + 1;
                if (done % 10 == 0 || done == total) {
                    log.info("[{}] 进度: {}/{}", opName, done, total);
                }
            } catch (java.util.concurrent.TimeoutException e) {
                future.cancel(true);
                // 取证: 单个 future 撑满 remaining 也没返回 = 这就是"卡住"本体 (不是连坐).
                // 生产数据里这是唯一真挂死的分支, 证据必须在这里取.
                if (!dumped) {
                    dumped = true;
                    StuckThreadDiagnostics.dumpStuck(opName);
                }
                // 连接/执行没在合理时间内完成, 归类为 CONNECT_TIMEOUT
                outcomes.add(failOutcome("等待结果超时", FailureCategory.CONNECT_TIMEOUT, task, op, config, dispatchBatch));
            } catch (java.util.concurrent.CancellationException e) {
                outcomes.add(failOutcome("任务被取消", null, task, op, config, dispatchBatch));
            } catch (Exception e) {
                outcomes.add(failOutcome("获取结果异常: " + e.getMessage(), null, task, op, config, dispatchBatch));
            }
        }
        return outcomes;
    }

    /**
     * 构造失败 outcome 并立即 dispatch 到 ResultHandler.
     * <p>
     * collectResults 的超时/取消/异常分支共用此工厂, 消除 4 段重复的
     * "new TaskResult → new TaskOutcome → add → dispatch" 模式.
     * <p>
     * 2026-09-08: 签名加 {@code SshTask task} 参数, 透传 {@code task.identity()} +
     * {@code task.targetId()} — 让超时/取消的 outcome 带 identity (不再被 dispatchResult
     * 的 identity null 守卫静默跳过) 和 targetId (ResultHandler 能定位到具体业务对象,
     * ItemWriter 能写 fail item). 无显式 category 分支用 {@link FailureCategory#UNKNOWN}
     * (旧 fail(identity, reason) 两参重载内部也是 UNKNOWN, 行为一致).
     */
    private <C extends SshOperationConfig, R extends OperationSummary> TaskOutcome failOutcome(
            String message, FailureCategory category, SshTask task,
            SshOperation<C, R> op, C config, List<TaskOutcome> dispatchBatch) {
        Instant now = Instant.now();
        TaskResult r = category != null
                ? TaskResult.fail(task.identity(), message, category, task.targetId())
                : TaskResult.fail(task.identity(), message, FailureCategory.UNKNOWN, task.targetId());
        TaskOutcome o = new TaskOutcome(r, now, now);
        dispatchResult(op, config, o, dispatchBatch);
        return o;
    }

    /**
     * 调度 Operation 的 ResultHandler 处理单个 outcome.
     * <p>
     * 失败 handler 仅 warn 不抛, 避免坏 handler 拖垮整批任务. handler == null
     * (Operation 未声明) 时静默跳过, 适用于纯只读 Operation.
     * <p>
     * 2026-11-19: {@code dispatchBatch != null} (parallelResultDispatch op) 时, 守卫通过后
     * 只把 outcome 攒进 batch, 由 execute 汇总前一次性交 handler.dispatch 并行写库;
     * batch == null 时走原有逐条同步写. 守卫逻辑两路径共用, 不重复.
     */
    private <C extends SshOperationConfig, R extends OperationSummary> void dispatchResult(
            SshOperation<C, R> op, C config, TaskOutcome outcome, List<TaskOutcome> dispatchBatch) {
        ResultHandler<C> handler = op.resultHandler();
        if (handler == null) return;
        // 防御性守卫: outcome 无 identity 时 ResultHandler 无法定位 host 写回, 静默跳过.
        // 2026-09-08 前 collectResults 的 future 超时/取消/异常分支产 null identity 是主要触发源;
        // 改造后 failOutcome 透传 task.identity() 不再产 null identity, 此守卫仅作兜底防御
        // (理论上 task.identity() 由各 op task 实现保证非 null, 此处不信任假设).
        if (outcome.result().identity() == null) {
            log.debug("[{}] 跳过 ResultHandler dispatch: outcome 无 identity", op.name());
            return;
        }
        // NOT_EXECUTED 守卫: 目标根本没轮到执行 (死线打穿/取消), 写 last_check_* 会产生
        // "假失败"污染账号状态 — 主机不可达 (TCP 预检) 等真实结论走正常 onFailure 写入,
        // 仅未执行的情况在此拦截. item 表由 worker 的 ItemWriter 照写, 审计不丢.
        if (outcome.result().category().orElse(null) == FailureCategory.NOT_EXECUTED) {
            log.debug("[{}] 跳过 ResultHandler dispatch: NOT_EXECUTED (未轮到执行) {}",
                    op.name(), outcome.result().identity());
            return;
        }
        // 并行分发: 攒批不写, 由 execute 汇总前统一 dispatch (守卫已过, 与逐条路径同一批 outcome)
        if (dispatchBatch != null) {
            dispatchBatch.add(outcome);
            return;
        }
        try {
            if (outcome.result().success()) {
                handler.onSuccess(outcome, config);
            } else {
                handler.onFailure(outcome, config);
            }
        } catch (RuntimeException e) {
            log.warn("[Pipeline] ResultHandler 异常 ({}, outcome={}): {}",
                    op.name(), outcome.result().identity(), e.toString());
        }
    }

    private void fillSummaryMeta(OperationSummary summary, OperationContext context, Instant start) {
        summary.setTaskResults(summary.getTaskResults() != null ? summary.getTaskResults() : List.of());
        summary.setContext(context);
        summary.setStartTime(start);
        summary.setEndTime(Instant.now());
    }
}
