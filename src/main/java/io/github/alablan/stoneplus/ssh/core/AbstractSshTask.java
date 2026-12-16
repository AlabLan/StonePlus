package io.github.alablan.stoneplus.ssh.core;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * SshTask 抽象基类.
 * <p>
 * 提供:
 * <ul>
 *     <li>异常捕获 (转 {@link TaskResult#fail}, 失败时 elapsed 由 Pipeline 层计算)</li>
 *     <li>{@code data} 累计 (子类 {@link #putData} 写入)</li>
 *     <li>本地计时 (仅 log 用, 不进 {@link TaskResult}; 真实 elapsed 由 Pipeline 端基于
 *         {@code SshTaskPipeline.runSingle} 入口统一填到 {@link TaskOutcome})</li>
 * </ul>
 * <p>
 * 子类只需实现 {@link #doExecute(SshConnection)}.
 *
 * @author Yanglf
 */
@Slf4j
public abstract class AbstractSshTask implements SshTask {

    private final Map<String, Object> dataBuffer = new HashMap<>();

    @Override
    public final TaskResult execute(SshConnection connection) {
        Instant start = Instant.now();
        try {
            log.debug("[{}] 开始执行 -> {}", name(), identity());
            TaskResult result = doExecute(connection);
            Duration localElapsed = Duration.between(start, Instant.now());
            log.debug("[{}] 执行完成 -> {} 成功={} 本地耗时={}ms",
                    name(), identity(), result.success(), localElapsed.toMillis());
            return result;
        } catch (Exception e) {
            Duration localElapsed = Duration.between(start, Instant.now());
            // cause 链倒序展开, 根因在最后一行; 保留 e 给 logback 渲染完整 stack trace
            log.warn("[{}] 执行异常 -> {} 本地耗时={}ms\n{}",
                    name(), identity(), localElapsed.toMillis(),
                    FailureCategory.formatCauseChain(e), e);
            // 异常 fallback 路径也透传 targetId, 保证反查能命中
            FailureCategory cat = FailureCategory.classifyFromThrowable(e);
            return TaskResult.fail(identity(), e.getMessage(), dataBuffer, cat, targetId());
        }
    }

    /**
     * 实际执行逻辑, 由子类实现.
     */
    protected abstract TaskResult doExecute(SshConnection connection);

    /** 写入 data (子类构造成功结果时使用) */
    protected void putData(String key, Object value) {
        dataBuffer.put(key, value);
    }

    /** 当前 data 快照 */
    protected Map<String, Object> dataSnapshot() {
        return Map.copyOf(dataBuffer);
    }
}
