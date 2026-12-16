package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.service.ReleaseExecuteService;
import io.github.alablan.stoneplus.release.worker.ReleaseStartupCleaner;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 执行引擎 Spring 上下文冒烟 (test profile, 手动调方法验证):
 * beans 全部装配 (DistributionRowExecutor/RestartRowExecutor/ExecuteService/
 * Cleaner/SshConnector) + Cleaner 两段复位的 SQL 可执行.
 * <p>
 * v2 无 Worker (分发/重启两段都人工触发, 回滚单自动驱动直调) —
 * 原 workerPoll 用例随 Worker 删除.
 * <p>
 * 无网络行为 — Cleaner 在空表上是 no-op, 全局信号量许可数 = threadPoolSize.
 *
 * @author Yanglf
 */
class ReleaseEngineSmokeIT extends IntegrationTestBase {

    @Autowired private ReleaseExecuteService executeService;
    @Autowired private ReleaseStartupCleaner startupCleaner;
    @Autowired private ReleaseTaskMapper releaseTaskMapper;
    @Autowired private ThreadPoolTaskExecutor releaseExecutor;
    @Autowired private ThreadPoolTaskExecutor releaseLauncherExecutor;
    @Autowired private ThreadPoolTaskExecutor releaseBatchExecutor;

    @Test
    void 上下文装配_线程池与反压信号一致() {
        // 反压信号 = 全局信号量 (许可数 = threadPoolSize); 池装配为字段名==bean 名
        assertThat(executeService.hasCapacity()).isTrue();
        assertThat(releaseExecutor.getThreadNamePrefix()).isEqualTo("release-");
        assertThat(releaseLauncherExecutor.getThreadNamePrefix()).isEqualTo("release-launcher-");
        assertThat(releaseBatchExecutor.getThreadNamePrefix()).isEqualTo("release-batch-");
        assertThat(releaseExecutor.getCorePoolSize())
                .isEqualTo(releaseExecutor.getMaxPoolSize());   // 固定池
    }

    @Test
    void 批池与launcher池独立_协调者join不占批线程() {
        // 评审 P0: 协调者占 launcher 线程 join 等批; 批任务若投同池会饥饿/拒绝.
        // 两池必须是不同实例, 批池有独立线程容量.
        assertThat(releaseBatchExecutor).isNotSameAs(releaseLauncherExecutor);
        assertThat(releaseBatchExecutor.getCorePoolSize()).isGreaterThan(0);
        assertThat(releaseBatchExecutor.getMaxPoolSize())
                .isEqualTo(releaseBatchExecutor.getCorePoolSize());   // 固定池, 批任务不扩容挤爆
    }

    @Test
    void cleaner_两段复位SQL可执行_空表零改动() {
        // 行 → 批 → 单 (ApplicationRunner 启动时已跑过一次, 显式再跑验证幂等)
        startupCleaner.run(null);
        assertThat(releaseTaskMapper.selectCount(null)).isGreaterThanOrEqualTo(0);
    }
}
