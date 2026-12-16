package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 草稿保存请求 (整集覆盖草稿区 + 乐观锁).
 *
 * @param policies      目标草稿全量 p 集
 * @param expectedToken 客户端持有的草稿 token (GET /draft/diff 或上一次 save 返回);
 *                      不一致 → POLICY_DRAFT_CONFLICT
 * @author Yanglf
 */
public record DraftSaveRequest(
        @NotNull List<DraftPolicyLine> policies,
        String expectedToken
) {
    public DraftSaveRequest {
        policies = List.copyOf(policies);
    }
}
