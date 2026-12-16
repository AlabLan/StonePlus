package io.github.alablan.stoneplus.process.ops;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskResult;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 通用服务批量操作 — 候选状态矩阵 + SKIPPED 数据约定 (单一真相源, 2026-10-27).
 * <p>
 * <h2>为什么收口到本类</h2>
 * 同一份候选矩阵在两处消费: Controller 提交侧 as-of-now 校验 (不合格进
 * {@code skipped[]}) 与批量 op 执行侧逐 item 新鲜重校验 (状态可能漂移,
 * 不合格落 SKIPPED item) — 不收口必然漂移 (设计文档 §4 冻结决策 #7).
 * <p>
 * <h2>候选矩阵 (冻结决策 #7, 不可推翻)</h2>
 * <ul>
 *     <li><b>bind</b>: DRAFT / READY / UNTRACKED — FAILED 排除
 *     (批量自动强绑可能掩盖真实故障, 留给单条"强绑恢复")</li>
 *     <li><b>start</b>: DRAFT / STOPPED / FAILED / UNTRACKED</li>
 *     <li><b>stop</b>: 仅 ACTIVE</li>
 *     <li><b>restart</b>: ACTIVE / READY / STOPPED / FAILED</li>
 * </ul>
 * bind/start 附加条件: includes 特征非空 (无特征草稿 → SKIP).
 * <p>
 * <h2>SKIPPED item 数据约定</h2>
 * {@code TaskResult.success(identity, data, targetId)} +
 * {@code data.status = "SKIPPED"} + {@code data.message} — 对齐探活批量化先例
 * (ProcessHealthCheckTask): 不算失败不污染业务态, item 行照写 (审计不丢),
 * ResultHandler 按 status 分派"不落库".
 *
 * @author Yanglf
 */
public final class ProcessBatchSupport {

    /** 批量绑定候选态 (FAILED 排除 — 见类注释矩阵) */
    public static final Set<ProcessBusinessState> BIND_CANDIDATES =
            EnumSet.of(ProcessBusinessState.DRAFT, ProcessBusinessState.READY,
                    ProcessBusinessState.UNTRACKED);

    /** 批量启动候选态 */
    public static final Set<ProcessBusinessState> START_CANDIDATES =
            EnumSet.of(ProcessBusinessState.DRAFT, ProcessBusinessState.STOPPED,
                    ProcessBusinessState.FAILED, ProcessBusinessState.UNTRACKED);

    /** 批量停止候选态 (仅 ACTIVE) */
    public static final Set<ProcessBusinessState> STOP_CANDIDATES =
            EnumSet.of(ProcessBusinessState.ACTIVE);

    /** 批量重启候选态 (DRAFT/UNTRACKED 拒 — 无唯一进程可重启) */
    public static final Set<ProcessBusinessState> RESTART_CANDIDATES =
            EnumSet.of(ProcessBusinessState.ACTIVE, ProcessBusinessState.READY,
                    ProcessBusinessState.STOPPED, ProcessBusinessState.FAILED);

    /** result_data 中标记 SKIPPED item 的键值 (探活先例约定) */
    public static final String STATUS_SKIPPED = "SKIPPED";

    private ProcessBatchSupport() {
        // 静态工具类
    }

    /**
     * 无特征草稿判定 (bind/start 附加条件): includes 为空 → 参与批量无意义
     * (匹配不出候选 / 启动后无法确认), 一律 SKIP.
     */
    public static boolean hasIncludes(ProcessManaged process) {
        return !ProcessPatternSpec.fromEntity(process).includes().isEmpty();
    }

    /**
     * 状态门 + 特征门统一判定.
     *
     * @return null = 可参与; 非 null = 跳过原因 (人类可读, 提交侧 skipped 与
     *         执行侧 SKIPPED message 共用同一文案)
     */
    public static String gateReason(ProcessManaged process, Set<ProcessBusinessState> candidates,
                                    String opLabel, boolean requirePatterns) {
        ProcessBusinessState state = process.getBusinessState();
        if (!candidates.contains(state)) {
            String allowed = candidates.stream()
                    .map(ProcessBusinessState::getCode).sorted()
                    .reduce((a, b) -> a + "/" + b).orElse("");
            return "当前状态=" + state + ", 批量" + opLabel + "仅支持 " + allowed;
        }
        if (requirePatterns && !hasIncludes(process)) {
            return "无包含特征 (无特征草稿), 批量" + opLabel + "无法匹配进程, 请先在特征匹配中补充";
        }
        return null;
    }

    /** 构造 SKIPPED item 的 result_data (探活先例: status + message 两键). */
    public static Map<String, Object> skippedData(String message) {
        return Map.of("status", STATUS_SKIPPED, "message", message);
    }

    /**
     * 业务终局失败 → {@code TaskResult.fail} (仅批量 op 使用, 2026-10-27).
     * <p>
     * {@link ProcessStartSupport} 的失败哲学是"命令已下发后观察定生死",
     * 观察结论一律 {@code TaskResult.success} + 业务结论在 data.code —
     * 这对单条 op 的 item 展示可行 (详情有 resultData), 但批量下
     * task 级 failedCount / 状态 (SUCCESS) 会把业务失败藏住
     * (9 启 1 败显示全成功 — 用户实测反馈).
     * <p>
     * 本方法把<strong>终局失败</strong> (START_NO_MATCH_TIMEOUT: 观察窗口
     * 耗尽仍未发现进程 = 明确的死结论, 非不确定) 转为 fail —
     * data 原样保留 (code/winner/message 不丢), ResultHandler 在
     * onFailure 按 code 分派落库 (与原 onSuccess 同语义);
     * 不确定类结局 (START_MATCH_MULTI / STOP_VERIFY_FAILED — 业务态
     * 保持待确认而非失败) 仍走 success. 单条 op 不做此转换
     * (v4 语义不动, item 行展示由前端按 resultData 派生兜齐).
     */
    public static TaskResult toBusinessFailureIfDefinitive(TaskResult r,
                                                              HostIdentity identity, String processId) {
        if (!r.success()) {
            return r;
        }
        Object code = r.data().get("code");
        if (LastChangeCode.START_NO_MATCH_TIMEOUT.name().equals(code)) {
            // failureReason 只放事实描述, "请检查…"指导文案留在 data.message
            // (item.error_message 列语义是"失败原因" — 2026-10-27 review P5)
            Object msg = r.data().get("message");
            String reason = msg instanceof String s && !s.isBlank()
                    ? factualReason(s)
                    : "启动命令已执行, 但观察窗口内未发现匹配进程";
            return new TaskResult(identity, false, reason, r.data(),
                    Optional.of(FailureCategory.COMMAND_FAILED), processId);
        }
        return r;
    }

    /**
     * 从带指导文案的 message 里截出事实部分 — 我方文案的固定模式是
     * "事实句。请…" / "事实句；必要时…" — 在第一条建议句前截断
     * (截断点找不到时原样返回, 宁可多带不丢事实).
     */
    static String factualReason(String message) {
        for (String marker : new String[] {"。请", "；请", "。必要时", "；必要时"}) {
            int cut = message.indexOf(marker);
            if (cut > 0) {
                return message.substring(0, cut + 1);
            }
        }
        return message;
    }
}
