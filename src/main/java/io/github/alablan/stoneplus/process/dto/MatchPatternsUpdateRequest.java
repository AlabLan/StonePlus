package io.github.alablan.stoneplus.process.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 仅更新特征 Request (与配置编辑 update 解耦) — v2 三组特征.
 * <p>
 * 字段白名单: {@code patterns} (必填包含特征) + {@code excludePatterns} / {@code cwdPattern}
 * (可选) — 只改 {@code match_patterns} / {@code exclude_patterns} / {@code cwd_pattern} 三列,
 * 不触碰 entryMode / deployPath / execStart / execStop / 业务态.
 * <p>
 * 语义 (v2, 2026-09-22):
 * <ul>
 *     <li>保存不再要求候选唯一 (=1 硬门槛已放开) — 支持分步迭代: 服务端仍跑 SSH 再匹,
 *     但只把真实候选数回填 lastMatchCount 供审计与前端即时反馈, 不拦截;
 *     唯一性守门在消费点 (confirm-bind / 探活 / 启动预匹配)</li>
 *     <li>结构校验照拦: 包含特征非空 / 包含∩排除为空 (同串既含又排恒 0 候选) /
 *     cwdPattern 必须绝对路径</li>
 *     <li>任意状态 (含 ACTIVE) 允许 — 不打断运行中进程 (SPEC §1.3 #18), 下次探活/重启按新特征匹配;
 *     ACTIVE 态后果提示由前端确认弹窗承担 (后端不拦)</li>
 *     <li>不存在 update 接口"null 即清空 execStart"的部分更新陷阱</li>
 * </ul>
 *
 * @author Yanglf
 */
public record MatchPatternsUpdateRequest(
        @NotEmpty List<@NotBlank @Size(max = 512) String> patterns,
        List<@NotBlank @Size(max = 512) String> excludePatterns,
        @Size(max = 512) String cwdPattern
) {}
