package io.github.alablan.stoneplus.process.estimate;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.task.estimate.TaskEstimate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 进程域任务预估单测 (2026-11-27) — 确定上界公式与档位文案.
 * <p>
 * 默认配置: grace=30 / killWait=5 / matchWindow=30 /
 * stopReviveWatch=20 / restartReviveWatch=0.
 * 上界公式: stop = 探测2 + 宽限(优雅) + killWait + 观察窗;
 * start = 命令3 + matchWindow; restart = stop + start.
 *
 * @author Yanglf
 */
class ProcessTaskEstimatorTest {

    private ProcessTaskEstimator estimator;
    private StonePlusProperties properties;

    @BeforeEach
    void setUp() {
        properties = new StonePlusProperties();
        estimator = new ProcessTaskEstimator(properties);
        // @type 多态解析依赖注册表 (op name → config class), 单测手工绑定
        io.github.alablan.stoneplus.ssh.core.SshOperationConfigTypeIdResolver.bind(java.util.Map.of(
                "processStop", io.github.alablan.stoneplus.process.ops.stop.ProcessStopConfig.class,
                "processStopBatch", io.github.alablan.stoneplus.process.ops.stop.ProcessStopBatchConfig.class,
                "processRestart", io.github.alablan.stoneplus.process.ops.restart.ProcessRestartConfig.class,
                "processRestartBatch", io.github.alablan.stoneplus.process.ops.restart.ProcessRestartBatchConfig.class));
    }

    // ============== stop 四档 ==============

    @Test
    void stop_force_noWatch_upperBound7() {
        // force + 不观察 (0) = 2 探测 + 0 宽限 + 5 killWait + 0 观察 = 7
        String json = """
                {"@type":"processStop","processId":"p1","force":true,"reviveWatchSeconds":0}""";
        TaskEstimate e = estimator.estimate("processStop", json);
        assertThat(e.getEstimatedSec()).isEqualTo(7);
        assertThat(e.getTitle()).contains("强制停止");
        assertThat(e.getHint()).contains("kill -9").contains("最长等死 5 秒").doesNotContain("观察");
    }

    @Test
    void stop_force_watch20_upperBound27() {
        String json = """
                {"@type":"processStop","processId":"p1","force":true,"reviveWatchSeconds":20}""";
        TaskEstimate e = estimator.estimate("processStop", json);
        assertThat(e.getEstimatedSec()).isEqualTo(27);
        assertThat(e.getHint()).contains("观察 20 秒").contains("守护进程");
    }

    @Test
    void stop_graceful_noWatch_upperBound37() {
        // 优雅 + 不观察 = 2 + 30 宽限 + 5 killWait + 0 = 37
        String json = """
                {"@type":"processStop","processId":"p1","force":false,"reviveWatchSeconds":0}""";
        TaskEstimate e = estimator.estimate("processStop", json);
        assertThat(e.getEstimatedSec()).isEqualTo(37);
        assertThat(e.getTitle()).doesNotContain("强制");
        assertThat(e.getHint()).contains("超过 30 秒").contains("升级为强制");
    }

    @Test
    void stop_graceful_watch20_upperBound57() {
        String json = """
                {"@type":"processStop","processId":"p1","reviveWatchSeconds":20}""";
        TaskEstimate e = estimator.estimate("processStop", json);
        assertThat(e.getEstimatedSec()).isEqualTo(57);
        assertThat(e.getHint()).contains("观察 20 秒");
    }

    @Test
    void stop_nullConfig_fallsBackDefaults_forceAbsentGracefulWatchDefault() {
        // configJson 缺失 (历史异常数据) → 全默认: 优雅 + 缺省观察窗
        TaskEstimate e = estimator.estimate("processStop", null);
        assertThat(e).isNotNull();
        assertThat(e.getEstimatedSec())
                .isEqualTo(2 + properties.getProcess().getStopGraceSec()
                        + properties.getProcess().getKillWaitSec()
                        + properties.getProcess().getStopReviveWatchSeconds());
    }

    @Test
    void stop_badJson_tolerated() {
        TaskEstimate e = estimator.estimate("processStop", "{not-json");
        assertThat(e).isNotNull();   // parse 失败按 config=null 全默认, 不抛
    }

    // ============== start / restart / bind ==============

    @Test
    void start_upperBound33() {
        TaskEstimate e = estimator.estimate("processStart", "{}");
        assertThat(e.getEstimatedSec()).isEqualTo(33);   // 命令 3 + matchWindow 30
        assertThat(e.getHint()).contains("最长 30 秒");
        assertThat(e.getTitle()).isEqualTo("正在启动…");
    }

    @Test
    void restart_force_noWatch_upperBound40() {
        // stop 侧 (force, restart 窗默认 0): 2+0+5+0=7; start 侧 3+30=33 → 40
        String json = """
                {"@type":"processRestart","processId":"p1","force":true}""";
        TaskEstimate e = estimator.estimate("processRestart", json);
        assertThat(e.getEstimatedSec()).isEqualTo(40);
        assertThat(e.getTitle()).contains("强制重启");
        assertThat(e.getHint()).contains("kill -9").contains("最长 30 秒");
    }

    @Test
    void restart_graceful_upperBound70() {
        // stop 侧: 2+30+5+0=37; start 33 → 70
        String json = """
                {"@type":"processRestart","processId":"p1"}""";
        TaskEstimate e = estimator.estimate("processRestart", json);
        assertThat(e.getEstimatedSec()).isEqualTo(70);
    }

    @Test
    void restart_debug_hintMentionsDebugLog() {
        String json = """
                {"@type":"processRestart","processId":"p1","force":true,"debug":true}""";
        TaskEstimate e = estimator.estimate("processRestart", json);
        assertThat(e.getHint()).contains("调试日志");
    }

    @Test
    void stopBatch_sameAsSingle() {
        // 批量=单条口径 (SSH 线程池 200 不破波次, 2026-11-27 用户拍板)
        String json = """
                {"@type":"processStopBatch","processIds":["a","b"],"force":true,"reviveWatchSeconds":0}""";
        TaskEstimate e = estimator.estimate("processStopBatch", json);
        assertThat(e.getEstimatedSec()).isEqualTo(7);
        assertThat(e.getTitle()).contains("强制停止");
    }

    @Test
    void bind_fixed3Sec() {
        TaskEstimate e = estimator.estimate("processBindBatch", "{}");
        assertThat(e.getEstimatedSec()).isEqualTo(3);
    }

    // ============== 不认识的 op ==============

    @Test
    void unknownOp_returnsNull() {
        assertThat(estimator.estimate("systemdRestart", "{}")).isNull();
        assertThat(estimator.estimate(null, "{}")).isNull();
    }

    // ============== yml 改值跟随 ==============

    @Test
    void estimateFollowsConfigChange() {
        properties.getProcess().setKillWaitSec(10);
        properties.getProcess().setStopReviveWatchSeconds(60);
        String json = """
                {"@type":"processStop","processId":"p1","force":true,"reviveWatchSeconds":null}""";
        TaskEstimate e = estimator.estimate("processStop", json);
        // 2 + 0 + 10 + 60 (null=跟随缺省 60)
        assertThat(e.getEstimatedSec()).isEqualTo(72);
        assertThat(e.getHint()).contains("最长等死 10 秒").contains("观察 60 秒");
    }
}
