package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 任务执行结果 - record 不可变.
 * <p>
 * 单个 SshTask 在某台主机上执行后产生的"语义结果", 包含:
 * <ul>
 *   <li>目标主机标识 {@link #identity}</li>
 *   <li>执行是否成功 {@link #success}</li>
 *   <li>失败原因 {@link #failureReason}</li>
 *   <li>业务数据 {@link #data} (Map 形式, 由各 Operation 自定义 key/value)</li>
 *   <li>失败分类 {@link #category} (成功时为 {@link Optional#empty()})</li>
 *   <li>业务标识 {@link #targetId} (语义由 task.op_name 决定,
 *       checkSsh=getExpireTime=accountId, collectHostInfo=accountId (实际使用的 SSH 账号),
 *       供 item writer 回填 used_account_id; 可为 null)</li>
 * </ul>
 * <p>
 * result 与 timing 关注点分离:
 * <ul>
 *   <li>本 record 只描述"发生了什么", 不含 elapsed / startTime / endTime.</li>
 *   <li>Pipeline 端负责填 timing, 写到 {@link TaskOutcome} 后再交给 Worker.</li>
 * </ul>
 * <p>
 * 设计要点:
 * <ul>
 *   <li>{@code data} 使用 {@link Map#copyOf} 保证不可变.</li>
 *   <li>成功路径走 {@link #success} 工厂, category 自动为 {@link Optional#empty()}
 *       (无失败 = 无分类, 避免 UNKNOWN 误导).</li>
 *   <li>失败路径走 {@link #fail} 重载, category 不传默认 UNKNOWN, 显式传 null 则降级为 empty.</li>
 *   <li>targetId 允许 null, 由调用方决定填什么.</li>
 * </ul>
 *
 * @author Yanglf
 */
public record TaskResult(
        HostIdentity identity,
        boolean success,
        String failureReason,
        Map<String, Object> data,
        Optional<FailureCategory> category,
        String targetId
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public TaskResult {
        Objects.requireNonNull(category, "category 不能为 null (成功用 Optional.empty())");
        data = data == null ? Map.of() : Map.copyOf(data);
        // targetId 允许 null (无业务标识的场景)
    }

    // ============== 静态工厂 (老签名保持, 内部 targetId=null) ==============

    /** 成功, 无 data. */
    public static TaskResult success(HostIdentity identity) {
        return new TaskResult(identity, true, null, Map.of(), Optional.empty(), null);
    }

    /** 成功, 带 data. */
    public static TaskResult success(HostIdentity identity, Map<String, Object> data) {
        return new TaskResult(identity, true, null, data, Optional.empty(), null);
    }

    /** 失败, 无 data, 无显式分类 (默认 UNKNOWN). */
    public static TaskResult fail(HostIdentity identity, String reason) {
        return new TaskResult(identity, false, reason, Map.of(),
                Optional.of(FailureCategory.UNKNOWN), null);
    }

    /** 失败, 带 data, 无显式分类 (默认 UNKNOWN). */
    public static TaskResult fail(HostIdentity identity, String reason, Map<String, Object> data) {
        return new TaskResult(identity, false, reason, data,
                Optional.of(FailureCategory.UNKNOWN), null);
    }

    /** 失败, 带显式分类. category 传 null 时降级为 {@link Optional#empty()} (等同成功语义, 防止误传). */
    public static TaskResult fail(HostIdentity identity, String reason, FailureCategory category) {
        return new TaskResult(identity, false, reason, Map.of(),
                Optional.ofNullable(category), null);
    }

    /** 失败, 带 data + 显式分类. category 传 null 时降级为 {@link Optional#empty()}. */
    public static TaskResult fail(HostIdentity identity, String reason, Map<String, Object> data,
                                  FailureCategory category) {
        return new TaskResult(identity, false, reason, data,
                Optional.ofNullable(category), null);
    }

    // ============== 静态工厂 (带 targetId) ==============

    /** 成功, 带 data + targetId. */
    public static TaskResult success(HostIdentity identity, Map<String, Object> data, String targetId) {
        return new TaskResult(identity, true, null, data, Optional.empty(), targetId);
    }

    /** 失败, 带显式分类 + targetId. */
    public static TaskResult fail(HostIdentity identity, String reason, FailureCategory category, String targetId) {
        return new TaskResult(identity, false, reason, Map.of(),
                Optional.ofNullable(category), targetId);
    }

    /** 失败, 带 data + 显式分类 + targetId. */
    public static TaskResult fail(HostIdentity identity, String reason, Map<String, Object> data,
                                  FailureCategory category, String targetId) {
        return new TaskResult(identity, false, reason, data,
                Optional.ofNullable(category), targetId);
    }

    // ============== 便捷方法 ==============

    public Optional<String> failureReasonOpt() {
        return Optional.ofNullable(failureReason);
    }

    public Optional<String> targetIdOpt() {
        return Optional.ofNullable(targetId);
    }

    @SuppressWarnings("unchecked")
    public <T> T data(String key) {
        return (T) data.get(key);
    }

    public <T> T data(String key, T defaultValue) {
        return data.containsKey(key) ? data(key) : defaultValue;
    }
}
