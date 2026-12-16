package io.github.alablan.stoneplus.process.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 通用服务批量操作请求体 (4 个批量端点共用, 2026-10-27).
 * <p>
 * 一个批量请求 = <strong>一个 task 装 N 个 item</strong> (模式 A, 对齐探活批量化
 * 先例 {@code submitHealthCheckScheduled}) — {@link #processIds} 是本批全部目标.
 * <p>
 * 字段按 op 取用: start/debug / stop/force+reviveWatchSeconds / restart/force+debug /
 * bind 无附加参数. 未被该 op 使用的字段忽略 (不报错, 前端 4 个调用共用本 record).
 *
 * <h2>校验分工</h2>
 * <ul>
 *     <li>本 record 只做结构校验 ({@code processIds} 非空)</li>
 *     <li>去重 / 单批上限 / 存在性 / 状态门在 Controller 提交侧完成
 *     (不合格进 {@code skipped[]}, 不阻断提交; 全部不合格 → 400 快速失败)</li>
 *     <li>{@code reviveWatchSeconds} 越界沿用 30_085 (与单条 stop 同口径:
 *     null / 0 / 1-120; 批量 UI 只发 0 或 20)</li>
 * </ul>
 *
 * @param processIds         目标纳管 ID 列表 (必填, 至少 1 个; 提交侧保序去重)
 * @param force              stop/restart 批量级统一布尔 (一次请求一个值作用于全量选中项;
 *                           逐条混选不存在 — 那种需求走单条路径)
 * @param reviveWatchSeconds stop 专用拉起观察窗: null=缺省 20s / 0=不观察 / 1-120=自定义
 *                           (2026-11-27 由 observeSeconds 改名; JsonAlias 兼容旧调用方)
 * @param debug              start/restart 调试启动 (stdout/stderr 重定向部署目录调试日志)
 * @author Yanglf
 */
public record ProcessBatchRequest(
        @NotEmpty(message = "processIds 不能为空")
        List<String> processIds,
        Boolean force,
        @JsonAlias("observeSeconds")
        Integer reviveWatchSeconds,
        Boolean debug) {
}
