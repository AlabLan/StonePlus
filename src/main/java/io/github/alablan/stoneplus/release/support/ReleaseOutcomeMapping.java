package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.TaskResult;

import java.util.Map;

/**
 * 发版行启停结局映射 (SPEC_RELEASE_ROLLBACK §6.2 STOP/START 行) — 纯函数, 全分支单测锁定.
 * <p>
 * <h2>STOP 六态 → 继续或失败 (红线 I6: 非 {STOPPED, ALREADY_DEAD} 绝不进入 BACKUP)</h2>
 * <ul>
 *     <li>STOPPED / ALREADY_DEAD → null (继续备份/落位)</li>
 *     <li>ALIVE → FAILED(STOP_FAILED, main_pid 保留 — 照单条 stop op 的 STOP_TIMEOUT 语义)</li>
 *     <li>REBIND / DRIFT_MULTI / UNVERIFIABLE → FAILED(STOP_VERIFY_FAILED)</li>
 * </ul>
 *
 * <h2>start data.code → 继续或失败 (D13 红线)</h2>
 * <ul>
 *     <li>START_MATCH_ACTIVE (轮询命中=1 自动绑定) → null (继续 VERIFY)</li>
 *     <li>START_PRE_MATCH_READY → FAILED(START_PRE_MATCH_OCCUPIED) — 平台未停的旧进程
 *     还在跑 = 上一步 STOP 未达成, 绝不能当作启动成功 (D13)</li>
 *     <li>START_NO_MATCH_TIMEOUT → FAILED(START_FAILED)</li>
 *     <li>START_MATCH_MULTI (预匹配或轮询候选=N) → FAILED(START_AMBIGUOUS)</li>
 *     <li>TaskResult.fail → FAILED(TIMEOUT / START_FAILED 按 FailureCategory 分派)</li>
 * </ul>
 *
 * @author Yanglf
 */
public final class ReleaseOutcomeMapping {

    private ReleaseOutcomeMapping() {
    }

    /** 映射结论: null = 继续下一步; 非 null = 行失败 (category + 用户可读文案) */
    public record Failure(ReleaseErrorCategory category, String message) {
    }

    /**
     * StopOutcome 六态映射 (§6.2 STOP 行).
     *
     * @return null = {STOPPED, ALREADY_DEAD} 继续落位; 非 null = 行失败
     */
    public static Failure stop(ProcessStopSupport.StopOutcome outcome) {
        return switch (outcome.status()) {
            case STOPPED, ALREADY_DEAD -> null;
            case ALIVE -> new Failure(ReleaseErrorCategory.STOP_FAILED,
                    outcome.message() != null ? outcome.message() : "停止命令已执行, 但进程仍存活, 停止超时");
            case REBIND, DRIFT_MULTI, UNVERIFIABLE -> new Failure(ReleaseErrorCategory.STOP_VERIFY_FAILED,
                    outcome.message() != null ? outcome.message()
                            : "停止结局不可信 (疑似守护拉起/多候选/验证失败), 文件未做任何改动");
        };
    }

    /**
     * start 结局映射 (§6.2 START 行). ProcessStartSupport 的失败哲学: 命令下发后的
     * 一切观察结论都是 {@code TaskResult.success} + 业务结论在 data.code — 这里按
     * data.code 分派; {@code TaskResult.fail} (连接级/轮询异常) 单独分派:
     * COMMAND_TIMEOUT 映射 TIMEOUT, 其余分类 (COMMAND_FAILED 等) 映射 START_FAILED.
     *
     * @return null = START_MATCH_ACTIVE 继续 VERIFY; 非 null = 行失败
     */
    public static Failure start(TaskResult result) {
        if (!result.success()) {
            FailureCategory cat = result.category().orElse(FailureCategory.COMMAND_FAILED);
            String reason = result.failureReason() != null ? result.failureReason() : "启动失败";
            ReleaseErrorCategory mapped = cat == FailureCategory.COMMAND_TIMEOUT
                    ? ReleaseErrorCategory.TIMEOUT : ReleaseErrorCategory.START_FAILED;
            return new Failure(mapped, reason);
        }
        Map<String, Object> data = result.data();
        String code = data.get("code") instanceof String s ? s : LastChangeCode.START_NO_MATCH_TIMEOUT.name();
        Object msg = data.get("message");
        String message = msg instanceof String s && !s.isBlank() ? s : null;
        return switch (code) {
            case "START_MATCH_ACTIVE" -> null;
            case "START_PRE_MATCH_READY" -> new Failure(ReleaseErrorCategory.START_PRE_MATCH_OCCUPIED,
                    message != null ? message
                            : "检测到疑似仍在运行的进程未被平台停止, 请先处理 (D13: 预匹配命中不视为启动成功)");
            case "START_MATCH_MULTI" -> new Failure(ReleaseErrorCategory.START_AMBIGUOUS,
                    message != null ? message : "特征匹配到多个进程, 无法唯一定位接管目标");
            default -> new Failure(ReleaseErrorCategory.START_FAILED,
                    message != null ? message : "启动命令已执行, 但观察窗口内未发现匹配进程");
        };
    }
}
