package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 发布单级停止策略回退语义锁定 (NULL 跟随默认 / 显式值覆盖).
 *
 * @author Yanglf
 */
class ReleaseStopPolicyTest {

    private final StonePlusProperties.Process proc = new StonePlusProperties.Process();

    @Test
    void force_仅FORCE为真_null与GRACEFUL跟随默认() {
        ReleaseTask task = new ReleaseTask();
        assertThat(ReleaseStopPolicy.isForce(null)).isFalse();
        assertThat(ReleaseStopPolicy.isForce(task)).isFalse();  // stopMode=null → 默认优雅

        task.setStopMode(ReleaseStopMode.GRACEFUL);
        assertThat(ReleaseStopPolicy.isForce(task)).isFalse();

        task.setStopMode(ReleaseStopMode.FORCE);
        assertThat(ReleaseStopPolicy.isForce(task)).isTrue();
    }

    @Test
    void 观察窗_null回退全局_显式0与120原样生效() {
        int global = proc.getStopReviveWatchSeconds();
        ReleaseTask task = new ReleaseTask();
        assertThat(ReleaseStopPolicy.effectiveReviveWatchSeconds(null, proc)).isEqualTo(global);
        assertThat(ReleaseStopPolicy.effectiveReviveWatchSeconds(task, proc)).isEqualTo(global);

        task.setStopObserveSeconds(0);   // 单轮裁决
        assertThat(ReleaseStopPolicy.effectiveReviveWatchSeconds(task, proc)).isZero();
        task.setStopObserveSeconds(120);
        assertThat(ReleaseStopPolicy.effectiveReviveWatchSeconds(task, proc)).isEqualTo(120);
    }
}
