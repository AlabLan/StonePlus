package io.github.alablan.stoneplus.permission.dto;

import io.github.alablan.stoneplus.permission.condition.ConditionNode;

import java.util.List;

/**
 * 草稿 vs 生效 diff (GET /admin/permission/draft/diff).
 *
 * @param hasDraft   草稿区是否存在 (无草稿时 items 恒空)
 * @param draftToken 草稿乐观锁 token (save 时回传 expectedToken)
 * @param items      diff 明细 (ADD=草稿新增 / REMOVE=草稿删除 / MODIFY=草稿变更)
 * @author Yanglf
 */
public record DraftDiffVO(
        boolean hasDraft,
        String draftToken,
        List<Item> items
) {
    public DraftDiffVO {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public record Item(
            /** ADD / REMOVE / MODIFY */
            String changeType,
            String subCode,
            String objCode,
            String ruleExpr,
            /** D11 双字段制: 条件编辑态原文 (反序列化回语法树供编辑器回显; 无条件的行 null). */
            ConditionNode conditionJson,
            String eft
    ) {
    }
}
