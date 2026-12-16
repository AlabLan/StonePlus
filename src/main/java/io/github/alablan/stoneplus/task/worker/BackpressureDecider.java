package io.github.alablan.stoneplus.task.worker;

/**
 * 反压判定器 — 纯函数, 无状态, 无 Spring 依赖, 易单元测试.
 * <p>
 * 触发场景: {@link GenericTaskWorker#poll()} 调用 {@link #isActive(int, int, double)}
 * 判定 {@code sshExecutor} 队列深度占比是否超过阈值.
 * <p>
 * 抽出原因 (2026-07-13):
 * <ul>
 *   <li>原 if 表达式直接写在 {@code poll()} 里, 反压逻辑测试需要完整 Spring context + sshd + DB,
 *       一次测试 ~30s, 跨 context 还会互相污染</li>
 *   <li>抽出后: 单元测试 ms 级覆盖全部边界 (队列空 / 边界等号 / 高 threshold / capacity=0 兜底),
 *       无需 Spring context / Mockito</li>
 *   <li>集成测试 (WorkerBackpressureE2EIT) 仍保留作为端到端证据, 与单元测试互补不冲突</li>
 * </ul>
 * <p>
 * 实现: <b>严格 &gt; 比较</b> — 队列深度恰好等于阈值时 <em>不</em> 反压, 与
 * {@link GenericTaskWorker#poll()} 原始实现一致 (保护单元测试对线).
 *
 * @author Yanglf
 */
public final class BackpressureDecider {

    private BackpressureDecider() {
        // 静态工具类, 不允许实例化
    }

    /**
     * 判定 sshExecutor 队列深度占比是否超过阈值.
     *
     * @param queueSize     当前队列深度 (即 {@code pool.getQueue().size()})
     * @param queueCapacity 队列总容量 (即 {@code queueSize + pool.getQueue().remainingCapacity()}),
     *                      0 表示线程池尚未初始化或队列未就绪
     * @param threshold     阈值 (0.0-1.0)
     * @return {@code true} = 反压中, 应跳过本轮 claim; {@code false} = 正常
     */
    public static boolean isActive(int queueSize, int queueCapacity, double threshold) {
        // 防御性: capacity <= 0 时 (线程池未初始化等边界), 不反压, 与原 if 表达式 (queueCapacity > 0 && ...)
        // 行为一致
        if (queueCapacity <= 0) {
            return false;
        }
        return (double) queueSize / queueCapacity > threshold;
    }
}
