package io.github.alablan.stoneplus.topology.dto;

import java.util.List;

/** 批量绑定提交结果 (accepted = 实际建绑定的 processId, 保序去重; 全部被跳过时不会到达 — 整单 400). */
public record TopoBindSubmitVO(List<String> accepted, List<TopoBindSkipVO> skipped) {

    public TopoBindSubmitVO {
        accepted = accepted == null ? List.of() : List.copyOf(accepted);
        skipped = skipped == null ? List.of() : List.copyOf(skipped);
    }
}
