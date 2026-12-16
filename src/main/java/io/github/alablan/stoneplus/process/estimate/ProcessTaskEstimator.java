package io.github.alablan.stoneplus.process.estimate;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartBatchConfig;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartConfig;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopBatchConfig;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopConfig;
import io.github.alablan.stoneplus.task.estimate.TaskEstimate;
import io.github.alablan.stoneplus.task.estimate.TaskEstimateContributor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 进程域任务预估 (2026-11-27) — {@link TaskEstimateContributor} 的进程域实现.
 * <p>
 * <b>确定上界公式</b> (秒, 基于默认配置的推导; yml 改值后自动跟随):
 * <pre>
 * 探测/信号/单轮 probe      ≈ 2      — 命令型按正常耗时 (含 SSH 往返)
 * KILL 等死                 = kill-wait-sec          (预算全额, 快死程序提前出循环)
 * TERM 优雅宽限             = stop-grace-sec         (预算全额)
 * 死后拉起观察窗            = reviveWatch 秒         (预算全额; 0=单轮裁决)
 * 启动匹配窗                = match-window           (预算全额; 起稳命中通常 2-4s)
 * exec_start                ≈ 0.5    — 父 bash 设计立即返回, 取整并入命令余量
 * </pre>
 * 各 op 上界:
 * <ul>
 *     <li>stop = 探测2 + 宽限(优雅) + KILL等死 + 观察窗
 *         → 强制不观察 8 / 强制观察 28 / 优雅不观察 38 / 优雅观察 58 (默认配置)</li>
 *     <li>start = 预匹配2 + exec1 + 匹配窗 → 33</li>
 *     <li>restart = stop + start (restart 侧观察窗用 restart-revive-watch-seconds)</li>
 *     <li>bind = 单轮匹配 ≈ 3</li>
 *     <li>批量 = 对应单条 (SSH 线程池 200, 批量不破波次, 用户拍板)</li>
 * </ul>
 * configJson 解析失败/null 容忍 — 返回 null 走无预估 (不阻断详情页).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessTaskEstimator implements TaskEstimateContributor {

    /** 命令型阶段正常耗时余量 (探测 + 信号 + 单轮 probe, 含 SSH 往返) */
    private static final int COMMAND_OVERHEAD_SEC = 2;

    /** exec_start (父 bash 立即返回) + 预匹配探测的启动侧命令余量 */
    private static final int START_COMMAND_SEC = 3;

    private final StonePlusProperties properties;

    @Override
    public TaskEstimate estimate(String opName, String configJson) {
        StonePlusProperties.Process pc = properties.getProcess();
        return switch (opName == null ? "" : opName) {
            case "processStop" -> estimateStop(
                    parse(configJson, ProcessStopConfig.class), pc, null);
            case "processStopBatch" -> estimateStopBatch(
                    parse(configJson, ProcessStopBatchConfig.class), pc);
            case "processStart" -> estimateStart(pc, false, null);
            case "processStartBatch" -> estimateStart(pc, false, null);
            case "processRestart" -> estimateRestart(parse(configJson, ProcessRestartConfig.class), pc, null);
            case "processRestartBatch" -> estimateRestartBatch(
                    parse(configJson, ProcessRestartBatchConfig.class), pc);
            case "processBindBatch" -> new TaskEstimate(3, "正在批量匹配特征并绑定…",
                    "对每个服务跑特征匹配：命中唯一进程自动绑定，多候选/未命中会在子项里标出。");
            case "processDetailCollect" -> new TaskEstimate(
                    (int) (10 + 3 * pc.getProbeTimeout().toSeconds()),
                    "正在采集进程扩展信息…",
                    "读取 /proc 进程画像、主机画像与环境变量（展示专用，不影响业务状态；"
                            + "每进程 3 条微读命令）。");
            default -> null;
        };
    }

    // ============== 停止 ==============

    private TaskEstimate estimateStop(ProcessStopConfig config,
                                      StonePlusProperties.Process pc, Integer batchN) {
        boolean force = config != null && Boolean.TRUE.equals(config.getForce());
        int watch = reviveWatchOrDefault(config == null ? null : config.getReviveWatchSeconds(),
                pc.getStopReviveWatchSeconds());
        return buildStopEstimate(force, watch, pc, batchN);
    }

    /** 批量 stop config 与单条同构但独立类 (processIds 是 List), 档位字段同名手工取 */
    private TaskEstimate estimateStopBatch(ProcessStopBatchConfig config,
                                           StonePlusProperties.Process pc) {
        boolean force = config != null && Boolean.TRUE.equals(config.getForce());
        int watch = reviveWatchOrDefault(config == null ? null : config.getReviveWatchSeconds(),
                pc.getStopReviveWatchSeconds());
        return buildStopEstimate(force, watch, pc, null);
    }

    /** stop 文案与秒数 — 单条/批量共用 (批量=单条口径, SSH 线程池不破波次) */
    private TaskEstimate buildStopEstimate(boolean force, int watch,
                                           StonePlusProperties.Process pc, Integer batchN) {
        // 上界 = 探测 2 + 宽限 (优雅) + KILL 等死 + 观察窗
        int sec = COMMAND_OVERHEAD_SEC + (force ? 0 : pc.getStopGraceSec())
                + pc.getKillWaitSec() + watch;
        String title = force ? "正在强制停止…" : "正在停止…";
        String hint;
        if (force) {
            hint = "已发送 kill -9，等待进程退出（最长等死 " + pc.getKillWaitSec() + " 秒）"
                    + (watch > 0
                       ? "；退出后继续观察 " + watch + " 秒，若被守护进程重新拉起会立即标记。"
                       : "；进程退出即判定成功。");
        } else {
            hint = "已发送停止信号，通常 1~2 秒退出；超过 " + pc.getStopGraceSec()
                    + " 秒未退出将自动升级为强制停止"
                    + (watch > 0
                       ? "；退出后再观察 " + watch + " 秒，防守护进程拉起。"
                       : "；进程退出即判定成功。");
        }
        return new TaskEstimate(sec, title, prefixBatch(hint, batchN));
    }

    // ============== 启动 ==============

    private TaskEstimate estimateStart(StonePlusProperties.Process pc, boolean debug,
                                       Integer batchN) {
        int sec = START_COMMAND_SEC + (int) (pc.getMatchWindow().getSeconds());
        String title = debug ? "正在启动（调试模式）…" : "正在启动…";
        String hint = "启动命令已下发，正在按特征确认起稳（通常几秒，最长 "
                + pc.getMatchWindow().getSeconds() + " 秒；慢启动服务才会用满窗口）"
                + (debug ? "；输出重定向到部署目录调试日志。" : "；启动成功后自动进入「运行中」。");
        return new TaskEstimate(sec, title, prefixBatch(hint, batchN));
    }

    // ============== 重启 ==============

    private TaskEstimate estimateRestart(ProcessRestartConfig config,
                                         StonePlusProperties.Process pc, Integer batchN) {
        return buildRestartEstimate(
                config != null && config.isForce(),
                config != null && config.isDebug(),
                pc, batchN);
    }

    /** 批量 restart config 独立类 (processIds List), 档位字段同名手工取 */
    private TaskEstimate estimateRestartBatch(ProcessRestartBatchConfig config,
                                              StonePlusProperties.Process pc) {
        return buildRestartEstimate(config != null && config.isForce(),
                config != null && config.isDebug(), pc, null);
    }

    /** restart 文案与秒数 — 单条/批量共用 */
    private TaskEstimate buildRestartEstimate(boolean force, boolean debug,
                                              StonePlusProperties.Process pc, Integer batchN) {
        int stopWatch = reviveWatchOrDefault(null, pc.getRestartReviveWatchSeconds());
        // stop 侧: 探测 2 + 宽限 (优雅) + KILL 等死 + restart 观察窗 (默认 0 单轮)
        int stopSec = COMMAND_OVERHEAD_SEC + (force ? 0 : pc.getStopGraceSec())
                + pc.getKillWaitSec() + stopWatch;
        // start 侧: 与启动同
        int startSec = START_COMMAND_SEC + (int) pc.getMatchWindow().getSeconds();
        String title = force ? "正在强制重启…" : "正在重启…";
        String hint = "先" + (force
                ? "发送 kill -9 终止（最长等死 " + pc.getKillWaitSec() + " 秒）"
                : "优雅终止（最长 " + pc.getStopGraceSec() + " 秒，超时自动升级强制停止）")
                + "；旧进程停止后启动新进程并确认起稳（最长 "
                + pc.getMatchWindow().getSeconds() + " 秒）"
                + (debug ? "；新进程输出重定向到部署目录调试日志。" : "；停不下来会中止并明确提示。");
        return new TaskEstimate(stopSec + startSec, title, prefixBatch(hint, batchN));
    }

    // ============== helper ==============

    /** null=缺省 (跟随 yml); 已含 @JsonAlias("observeSeconds") 兼容, 此处只做回退 */
    private static int reviveWatchOrDefault(Integer configured, int fallback) {
        return configured != null ? configured : fallback;
    }

    private static String prefixBatch(String hint, Integer batchN) {
        return batchN != null ? "共 " + batchN + " 个目标并行执行：" + hint : hint;
    }

    private <T> T parse(String configJson, Class<T> type) {
        if (configJson == null || configJson.isBlank()) {
            return null;
        }
        // JsonUtils.fromJson 解析失败返回 null (不抛) — 正好是 config=null 全默认语义
        return JsonUtils.fromJson(configJson, type);
    }

    /** 占位: 批量条数 (预留, 当前批量=单条口径不插数量) */
    @SuppressWarnings("unused")
    private static Integer batchCount(List<String> ids) {
        return ids == null ? null : ids.size();
    }
}
