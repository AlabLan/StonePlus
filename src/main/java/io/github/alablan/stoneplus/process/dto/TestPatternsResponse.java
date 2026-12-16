package io.github.alablan.stoneplus.process.dto;

import java.util.List;

/**
 * 实时测试特征 Response.
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §3.6}:
 * <ul>
 *     <li>{@code matchCount} - 候选数</li>
 *     <li>{@code candidates} - 候选列表 (空 = 无匹配)</li>
 *     <li>{@code matchUnique} - true 表示 {@code matchCount == 1} (与业务状态无关),
 *     前端 "保存特征" 与 "绑定 PID" 按钮共同的可用性判定 — v3 强绑 (2026-09-09) 后绑定不再按
 *     业务态收口, 候选唯一即可保存 / 绑定 (含 ACTIVE 改绑)</li>
 * </ul>
 * <p>
 * 历史: 原 {@code isReady} 字段 (business_state ∈ {READY,DRAFT} && matchCount==1, 旧
 * "确认绑定"可用性判定) 随 v3 强绑扩展删除 — 绑定按钮改用 {@code matchUnique}, 该字段失去消费者。
 *
 * @author Yanglf
 */
public record TestPatternsResponse(
        int matchCount,
        List<ProcessCandidateVO> candidates,
        boolean matchUnique
) {}