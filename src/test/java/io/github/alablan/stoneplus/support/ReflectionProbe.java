package io.github.alablan.stoneplus.support;

import io.github.alablan.stoneplus.ssh.core.SshTaskPipeline;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.concurrent.Semaphore;

/**
 * 反压测试反射工具 - 集中访问 {@code sshPermits} 等私有字段.
 * <p>
 * {@link SshTaskPipeline} 的 {@code sshPermits} 字段是 private final, 测试需用反射
 * 读取其状态 (e.g. {@link Semaphore#availablePermits()}). 集中此工具便于一处维护反射
 * 路径, 字段重命名时只需改这一处.
 *
 * @author Yanglf
 */
public final class ReflectionProbe {

    private ReflectionProbe() {}

    /**
     * 拿到 SshTaskPipeline 的 sshPermits (Semaphore) 实例.
     */
    public static Semaphore sshPermits(SshTaskPipeline pipeline) {
        return (Semaphore) ReflectionTestUtils.getField(pipeline, "sshPermits");
    }

    /**
     * 拿当前 SshTaskPipeline 的可用 permit 数.
     */
    public static int availablePermits(SshTaskPipeline pipeline) {
        Semaphore s = sshPermits(pipeline);
        return s == null ? -1 : s.availablePermits();
    }

    /**
     * 通用字段读取 (兜底, 私有反射集中点).
     */
    public static <T> Optional<T> field(Object target, String name, Class<T> type) {
        Object value = ReflectionTestUtils.getField(target, name);
        if (value == null) return Optional.empty();
        if (!type.isInstance(value)) {
            throw new IllegalStateException("字段 " + name + " 类型不匹配: 期望 "
                    + type.getSimpleName() + ", 实际 " + value.getClass().getSimpleName());
        }
        return Optional.of(type.cast(value));
    }
}