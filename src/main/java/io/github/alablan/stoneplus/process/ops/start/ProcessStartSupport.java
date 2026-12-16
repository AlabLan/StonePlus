package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.process.command.ProcessStartCommandBuilder;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 进程纳管 start 阶段共享执行器 (v2, 2026-09-01) — start op 与 restart op 的 start 阶段共用.
 * <p>
 * 抽出原因: v1 restart 内部有一份重复的 start 逻辑 (doStartMatchOnly / buildStartResult),
 * 与 start op 漂移 (restart 还停留在「固定 3s 宽限 + 单次匹配」); 抽成单一实现后两者行为完全对齐:
 * <ol>
 *     <li><b>预特征匹配</b> (复用连接): 候选=1 → READY (START_PRE_MATCH_READY, 未执行启动命令,
 *     变更原因/详情引导确认绑定) / 候选=N → DRAFT, 立即返回不执行启动命令
 *     (防重复拉起; 对 restart 而言, 这同时是 stop 阶段的"已死确认" — stop 没杀干净时候选≠0,
 *     不会重复启动)</li>
 *     <li><b>exec_start 命令</b> (execStart 为空 = 纳管已运行, 预匹配=0 时直接 FAILED 无命令可跑)</li>
 *     <li><b>多轮轮询特征匹配</b>: 每 pollMs 匹配一次, 总窗口 windowMs — 候选=1 →
 *     <strong>ACTIVE (START_MATCH_ACTIVE, v3 自动绑定 PID 进运行态)</strong> /
 *     候选=N → DRAFT / 窗口耗尽仍 0 → FAILED (START_NO_MATCH_TIMEOUT); 轮询异常 → FAILED「启动未确认」</li>
 * </ol>
 * <p>
 * 数据契约 (TaskResult.data): {@code matchCount} / {@code code} / {@code preMatch} (可选) /
 * {@code winner} (可选) / {@code meta} (可选) / {@code message} (可选, 覆盖 ResultHandler 默认文案).
 * 业务态由各 op 的 ResultHandler 按 code 决定 (start: ACTIVE/READY/DRAFT/FAILED; restart 同).
 *
 * <h2>候选=1 双语义 (v3)</h2>
 * <ul>
 *     <li>启动命令<strong>已执行</strong>后轮询命中 → START_MATCH_ACTIVE → ResultHandler 调
 *     {@code applyStartAutoBind} 写 main_pid + ACTIVE — 进程是我们亲手拉起的, 无需用户再确认</li>
 *     <li>启动前<strong>预匹配</strong>发现进程已在运行 → START_PRE_MATCH_READY → READY (不写 main_pid),
 *     变更原因/详情提示「未执行启动命令, 引导进特征匹配确认 PID 后绑定」</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
public final class ProcessStartSupport {

    /** 启动后特征匹配轮询总窗口 (ms) — 多轮轮询覆盖慢启动进程 (对齐 stop 观察窗口 20s) */
    public static final long MATCH_WINDOW_MS = 20_000L;

    /** 启动后特征匹配轮询间隔 (ms) */
    public static final long MATCH_POLL_MS = 2_000L;

    /**
     * exec_start 命令单独超时的历史默认值 (父 bash 立即返回, 设短一些).
     * 运行期实际值来自配置 {@code stone-plus.process.exec-start-timeout} (默认 8s),
     * 由 op 层透传; 本常量仅作兼容入口的兜底默认.
     */
    public static final long EXEC_START_TIMEOUT_MS = 8_000L;

    private ProcessStartSupport() {
        // 静态工具类
    }

    /**
     * 执行 start 阶段 (预匹配短路 → exec_start → 多轮轮询), 返回携带 data 的 TaskResult.
     * <p>
     * 调用方 (op 的 Task) 负责:
     * <ul>
     *     <li>业务态防御校验 (start: DRAFT/STOPPED/FAILED/UNTRACKED; restart: ACTIVE/READY/STOPPED/FAILED)</li>
     *     <li>连接建立 (Pipeline 注入, 本方法全程复用不新建)</li>
     * </ul>
     * <h2>失败哲学 v4 (2026-10-26, 与 stop 对齐)</h2>
     * 启动命令<strong>已下发</strong>之后的一切不确定 (exec 异常/超时、exit≠0 且无输出)
     * 都<strong>不立即判失败</strong> — 先进观察轮询, 由特征匹配定生死:
     * <ul>
     *     <li>命中候选=1 → ACTIVE 自动绑定 (命令"超时"但 setsid 已 fork 的场景被正确接管,
     *     修复"标失败但实际启动成功");</li>
     *     <li>窗口耗尽仍 0 → FAILED, 文案附带 exec 异常上下文 (诊断信息不丢);</li>
     *     <li>轮询期匹配异常 (连接级故障无法观察) → FAILED "状态未确认"
     *     (下次 start 预匹配兜住).</li>
     * </ul>
     * <b>不对称的合理性</b>: 预匹配 (exec 之前) 失败仍然快速失败 — 启动盲发有双拉起风险,
     * 观察不到就不能发; exec 之后命令不可撤回, 只有观察是安全动作.
     *
     * @param debugStart        调试启动模式 — true 时业务进程 stdout/stderr 重定向到部署目录
     *                          {@code .stoneplus-debug-start.log} (覆盖写), 供启动失败排障; 正常模式走 /dev/null
     * @param execStartTimeoutMs exec_start 单条命令超时 (配置 exec-start-timeout)
     */
    public static TaskResult run(HostIdentity identity, SshConnection connection,
                                 ProcessManaged process, ProcessPatternMatcher patternMatcher,
                                 long windowMs, long pollMs, long execStartTimeoutMs, boolean debugStart) {
        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(process);

        // 1. 预特征匹配 (复用连接) — 进程可能其实已在运行 (重复点击 / 手动起过 / 上次 start 超时但实际成功 /
        //    对 restart: stop 阶段没杀干净).
        //    候选=1 → READY (未执行启动命令, 变更原因/详情引导确认绑定); 候选=N → DRAFT; 候选=0 才执行命令
        List<ProcessCandidate> pre = patternMatcher.match(connection, spec);
        int preCount = pre.size();
        if (preCount == 1) {
            ProcessCandidate winner = pre.get(0);
            ProcessCandidate.Meta meta = readMetaQuietly(process, connection, patternMatcher, winner.pid());
            Map<String, Object> data = new HashMap<>();
            data.put("matchCount", 1);
            data.put("code", LastChangeCode.START_PRE_MATCH_READY.name());
            data.put("preMatch", true);
            data.put("winner", winner);
            if (meta != null) data.put("meta", meta);
            data.put("message", "启动前已通过特征匹配发现进程在运行 (PID=" + winner.pid()
                    + ")，未执行启动命令。可进入「特征匹配」查看该进程详情，确认无误后再绑定接管。");
            return TaskResult.success(identity, data, process.getId());
        }
        if (preCount > 1) {
            Map<String, Object> data = new HashMap<>();
            data.put("matchCount", preCount);
            data.put("code", LastChangeCode.START_MATCH_MULTI.name());
            data.put("preMatch", true);
            data.put("message", "启动前已通过特征匹配发现 " + preCount
                    + " 个进程，特征不唯一无法接管，未执行启动命令。请在「特征匹配」中调整特征使候选唯一后重试。");
            return TaskResult.success(identity, data, process.getId());
        }

        // 2. execStart 为空 (纳管已运行入口, 无启动命令) — 预匹配=0 无进程可认领 → FAILED
        if (process.getExecStart() == null || process.getExecStart().isBlank()) {
            log.info("[processStart] {} 无 execStart (纳管已运行) 且预匹配=0, 启动失败", process.getId());
            Map<String, Object> data = new HashMap<>();
            data.put("matchCount", 0);
            data.put("code", LastChangeCode.START_NO_MATCH_TIMEOUT.name());
            data.put("message", "纳管已运行但未发现匹配进程，且无启动命令可执行，已标记为启动失败。"
                    + "请先在「特征匹配」中确认特征后重试。");
            return TaskResult.success(identity, data, process.getId());
        }

        // 3. 构建 exec_start 命令 (路径 1 / 路径 2 自动分支) + SSH exec (父 bash 立即返回, exit code 不可信)
        //    调试启动: stdout/stderr 重定向到部署目录 .stoneplus-debug-start.log (覆盖写), 供排障
        String startCmd = ProcessStartCommandBuilder
                .buildStartCommand(process.getDeployPath(), process.getExecStart(), debugStart);
        log.info("[processStart] {} 跑命令 (debug={}): {}", process.getId(), debugStart, startCmd);

        // 失败哲学 v4: 命令已下发后的不确定 (exec 异常 / exit≠0 且无输出) 不立即判失败 —
        // setsid 可能已经 fork (通道超时断开杀不死它), 进观察轮询由特征匹配定生死.
        String execAnomaly = null;
        try {
            connection.exec(startCmd, null, execStartTimeoutMs);
        } catch (Exception e) {
            log.warn("[processStart] exec 异常, 命令可能已执行, 进入观察: processId={} error={}",
                    process.getId(), e.getMessage());
            execAnomaly = "命令执行异常: " + e.getMessage();
        }

        // 4. 多轮轮询特征匹配 (复用同一连接, 对齐 stop v3 死后观察):
        //    每 pollMs 匹配一次, 总窗口 windowMs — 候选=1 → READY / N → DRAFT / 窗口耗尽仍 0 → FAILED
        long deadline = System.currentTimeMillis() + windowMs;
        while (System.currentTimeMillis() < deadline) {
            List<ProcessCandidate> candidates;
            try {
                candidates = patternMatcher.match(connection, spec);
            } catch (Exception e) {
                // 轮询匹配异常 (SSH 抖动 / 连接断开): 启动命令已下发, 状态未确认 —
                // 落 FAILED + 明确"未确认"文案 (进程可能已起来, 下次 start 预匹配会兜住)
                log.warn("[processStart] 轮询特征匹配异常, 启动未确认: processId={} error={}",
                        process.getId(), e.getMessage());
                return TaskResult.fail(identity,
                        "启动命令已下发，但特征匹配异常，进程状态未确认"
                                + "（下发结果: " + (execAnomaly != null ? execAnomaly : "已执行")
                                + "）：" + e.getMessage(),
                        FailureCategory.COMMAND_FAILED, process.getId());
            }
            int matchCount = candidates.size();
            if (matchCount == 1) {
                ProcessCandidate winner = candidates.get(0);
                ProcessCandidate.Meta meta = readMetaQuietly(process, connection, patternMatcher, winner.pid());
                Map<String, Object> data = new HashMap<>();
                data.put("matchCount", 1);
                // v2: 启动命令已执行后命中唯一候选 → 自动绑定进 ACTIVE (运行态), 无需用户再确认
                data.put("code", LastChangeCode.START_MATCH_ACTIVE.name());
                data.put("winner", winner);
                if (meta != null) data.put("meta", meta);
                data.put("message", "启动命令已执行，特征匹配命中唯一进程 (PID=" + winner.pid()
                        + ")，已自动绑定并进入运行状态。");
                return TaskResult.success(identity, data, process.getId());
            }
            if (matchCount > 1) {
                Map<String, Object> data = new HashMap<>();
                data.put("matchCount", matchCount);
                data.put("code", LastChangeCode.START_MATCH_MULTI.name());
                data.put("message", "启动命令已执行，但特征匹配到 " + matchCount
                        + " 个进程，特征不唯一无法接管。请在「特征匹配」中调整特征使候选唯一后重试。");
                return TaskResult.success(identity, data, process.getId());
            }
            // 候选=0 → 等下一轮
            try {
                Thread.sleep(pollMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                log.warn("[processStart] 轮询等待被中断: processId={}", process.getId());
            }
        }

        // 5. 窗口耗尽仍 0 → START_NO_MATCH_TIMEOUT (文案附带 exec 异常上下文, 诊断信息不丢)
        Map<String, Object> data = new HashMap<>();
        data.put("matchCount", 0);
        data.put("code", LastChangeCode.START_NO_MATCH_TIMEOUT.name());
        data.put("message", execAnomaly != null
                ? "启动命令下发异常（" + execAnomaly + "），观察 " + (windowMs / 1000)
                        + " 秒未发现匹配进程，已标记为启动失败。请检查启动命令与进程特征，"
                        + "必要时用 ?debug=true 查看启动日志。"
                : "启动命令已执行，但观察 " + (windowMs / 1000)
                        + " 秒后仍未发现匹配进程，已标记为启动失败。请检查启动命令与进程特征是否匹配。");
        return TaskResult.success(identity, data, process.getId());
    }

    /** 兼容入口 (正常模式, exec 超时取历史默认) — 既有测试 / 旧调用方使用 */
    public static TaskResult run(HostIdentity identity, SshConnection connection,
                                 ProcessManaged process, ProcessPatternMatcher patternMatcher,
                                 long windowMs, long pollMs, boolean debugStart) {
        return run(identity, connection, process, patternMatcher,
                windowMs, pollMs, EXEC_START_TIMEOUT_MS, debugStart);
    }

    /** 兼容入口 (正常模式) — 既有测试 / 旧调用方使用 */
    public static TaskResult run(HostIdentity identity, SshConnection connection,
                                 ProcessManaged process, ProcessPatternMatcher patternMatcher,
                                 long windowMs, long pollMs) {
        return run(identity, connection, process, patternMatcher, windowMs, pollMs, false);
    }

    /** 读 /proc meta (失败仅 warn, 不阻塞主流程 — SPEC §3.7); 复用连接版 */
    private static ProcessCandidate.Meta readMetaQuietly(ProcessManaged process, SshConnection connection,
                                                         ProcessPatternMatcher patternMatcher, Integer pid) {
        try {
            return patternMatcher.readProcMeta(connection, pid);
        } catch (Exception e) {
            log.warn("[processStart] 读 /proc 失败: processId={} pid={} error={}",
                    process.getId(), pid, e.getMessage());
            return null;
        }
    }
}
