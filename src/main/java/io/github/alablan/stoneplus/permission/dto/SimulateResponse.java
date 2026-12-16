package io.github.alablan.stoneplus.permission.dto;

import java.util.List;
import java.util.Map;

/**
 * 正向仿真响应.
 *
 * @param allowed     判定结果
 * @param explains    enforceEx 解释 (命中/否决的策略行文本)
 * @param ctxSnapshot 实际参与判定的 ctx (Phase 2 = ctxOverride 透传)
 * @author Yanglf
 */
public record SimulateResponse(
        String targetType,
        String targetId,
        String subject,
        String permCode,
        String scope,
        boolean allowed,
        List<String> explains,
        Map<String, Object> ctxSnapshot
) {
    public SimulateResponse {
        explains = explains == null ? List.of() : List.copyOf(explains);
        ctxSnapshot = ctxSnapshot == null ? Map.of() : Map.copyOf(ctxSnapshot);
    }
}
