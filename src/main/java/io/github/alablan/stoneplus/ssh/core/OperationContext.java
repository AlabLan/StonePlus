package io.github.alablan.stoneplus.ssh.core;

import io.github.alablan.stoneplus.common.constants.DemoConstants;
import lombok.Builder;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 操作执行上下文.
 * <p>
 * 在一次 Operation 执行的完整生命周期中传递, 携带:
 * <ul>
 *     <li>触发人 (用户/系统/定时任务)</li>
 *     <li>traceId (链路追踪)</li>
 *     <li>超时配置</li>
 *     <li>告警配置</li>
 *     <li>attributes 透传键值 (业务方自定义)</li>
 * </ul>
 * <p>
 * 通过 Spring Bean 创建, 由 Orchestrator 在调度 Operation 前构造.
 *
 * @author Yanglf
 */
@Builder(toBuilder = true)
public record OperationContext(
        String operator,
        String traceId,
        Duration timeout,
        List<String> alarmPhones,
        Map<String, Object> attributes
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public OperationContext {
        timeout = timeout == null ? Duration.ofMinutes(5) : timeout;
        alarmPhones = alarmPhones == null ? List.of() : List.copyOf(alarmPhones);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    /** 创建系统触发的默认上下文 */
    public static OperationContext system() {
        return OperationContext.builder()
                .operator(DemoConstants.DEMO_OPERATOR)
                .traceId(generateTraceId())
                .build();
    }

    /** 创建用户触发的上下文 */
    public static OperationContext of(String operator) {
        return OperationContext.builder()
                .operator(operator)
                .traceId(generateTraceId())
                .build();
    }

    @SuppressWarnings("unchecked")
    public <T> T attr(String key) {
        return (T) attributes.get(key);
    }

    public <T> T attr(String key, T defaultValue) {
        return attributes.containsKey(key) ? attr(key) : defaultValue;
    }

    private static String generateTraceId() {
        return Long.toHexString(System.currentTimeMillis()) +
                Integer.toHexString((int) (Math.random() * 0xFFFF));
    }
}
