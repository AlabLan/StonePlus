package io.github.alablan.stoneplus.task.worker;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BackpressureDecider} 纯函数单元测试 — ms 级, 无 Spring / 无 Mockito.
 * <p>
 * 与 {@code WorkerBackpressureE2EIT} 互补:
 * <ul>
 *   <li>本测试: 反压判定的纯逻辑 (8 个边界), 验证 if 表达式所有分支</li>
 *   <li>E2E: real Worker + real sshd + real sshExecutor 端到端, 验证集成行为</li>
 * </ul>
 *
 * @author Yanglf
 */
class BackpressureDeciderTest {

    private static final int CAPACITY = 10;

    @Test
    @DisplayName("1. 队列空 (0/10) → 不反压")
    void shouldNotBeActiveWhenQueueEmpty() {
        assertThat(BackpressureDecider.isActive(0, CAPACITY, 0.5)).isFalse();
    }

    @Test
    @DisplayName("2. 队列深度 4/10 = 40% < threshold 50% → 不反压")
    void shouldNotBeActiveBelowThreshold() {
        assertThat(BackpressureDecider.isActive(4, CAPACITY, 0.5)).isFalse();
    }

    @Test
    @DisplayName("3. 队列深度 5/10 = 50% = threshold → 不反压 (严格 >, 不含等号)")
    void shouldNotBeActiveAtExactThreshold() {
        assertThat(BackpressureDecider.isActive(5, CAPACITY, 0.5)).isFalse();
    }

    @Test
    @DisplayName("4. 队列深度 6/10 = 60% > threshold 50% → 反压")
    void shouldBeActiveAboveThreshold() {
        assertThat(BackpressureDecider.isActive(6, CAPACITY, 0.5)).isTrue();
    }

    @Test
    @DisplayName("5. 队列满 (10/10 = 100%) > 50% → 反压")
    void shouldBeActiveWhenQueueFull() {
        assertThat(BackpressureDecider.isActive(CAPACITY, CAPACITY, 0.5)).isTrue();
    }

    @Test
    @DisplayName("6. threshold=0.9, 队列深度 9/10 = 90% = threshold → 不反压 (严格 >)")
    void shouldNotBeActiveAtHighThresholdExact() {
        assertThat(BackpressureDecider.isActive(9, CAPACITY, 0.9)).isFalse();
    }

    @Test
    @DisplayName("7. threshold=0.9, 队列深度 10/10 = 100% > 90% → 反压")
    void shouldBeActiveAboveHighThreshold() {
        assertThat(BackpressureDecider.isActive(CAPACITY, CAPACITY, 0.9)).isTrue();
    }

    @Test
    @DisplayName("8. 队列容量为 0 (线程池未初始化) → 不反压 (防御性, 与原 if 行为一致)")
    void shouldNotBeActiveWhenCapacityZero() {
        assertThat(BackpressureDecider.isActive(0, 0, 0.5)).isFalse();
        // 即便 queueSize > 0, capacity=0 也不反压 (不会出现除零或异常)
        assertThat(BackpressureDecider.isActive(5, 0, 0.5)).isFalse();
    }
}
