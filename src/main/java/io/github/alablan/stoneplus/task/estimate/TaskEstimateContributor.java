package io.github.alablan.stoneplus.task.estimate;

import javax.annotation.Nullable;

/**
 * 任务运行预估 SPI (2026-11-27) — task 详情页「运行中遮罩」的
 * 预计时长 (确定上界) 与流程预告文案的单一真相源.
 * <p>
 * 背景: 前端 {@code OBSERVE_META} 硬编码 (60s/90s/150s 一刀切) 与
 * 用户实际选择的档位 (force / reviveWatchSeconds) 双错配 — 选「不观察」
 * 实际 ~5s 完成, 页面仍按 60s 倒数. 决定预估的三件事只有后端知道:
 * configJson 里用户的档位选择 / yml 实际配置值 / op 语义,
 * 因此预估与文案都在后端生成, 前端只做渲染.
 * <p>
 * 口径 (用户拍板): <b>确定上界</b> — 实际耗时不可知, 但上界可确定:
 * <ul>
 *     <li>预算型 (等死/观察窗/匹配窗) 全额计入 — 是墙钟预算, 上界就是预算值</li>
 *     <li>命令型 (探测/信号/exec) 按正常耗时计入 — 上界含小命令超时
 *     会把病态主机 (挂死 5s) 当日常, 预估失去指导意义; 正常 1-2s 更贴近真实上界</li>
 * </ul>
 * <p>
 * SPI 模式对齐 {@link io.github.alablan.stoneplus.option.api.OptionProvider}:
 * 每个业务域实现一个 bean, task 域只认接口. 无贡献者的 op
 * (systemd 系等) 前端维持通用转圈, 不做预估.
 *
 * @author Yanglf
 */
public interface TaskEstimateContributor {

    /**
     * 计算指定任务的运行预估.
     *
     * @param opName     task.opName (如 processStop / processStopBatch)
     * @param configJson task.config_json (含 @type 多态标记; null/坏 JSON 容忍,
     *                   返回 null 走无预估)
     * @return null = 本贡献者不认识该 op (或配置无法解析), 其他贡献者可接手
     */
    @Nullable
    TaskEstimate estimate(String opName, @Nullable String configJson);
}
