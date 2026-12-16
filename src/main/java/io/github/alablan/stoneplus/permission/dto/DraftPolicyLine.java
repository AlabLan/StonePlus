package io.github.alablan.stoneplus.permission.dto;

import io.github.alablan.stoneplus.permission.condition.ConditionNode;
import jakarta.validation.constraints.NotBlank;

/**
 * 草稿策略行 (编辑态 DTO, sub 以角色码表达, service 层拼 r:{code}).
 *
 * @param roleCode      目标角色码
 * @param objCode       权限点编码 (容许 xxx:* 尾通配)
 * @param ruleExpr      ABAC 表达式 (Aviator); null/blank → no_rule.
 *                      <b>与 conditionJson 二选一</b>: 给了 conditionJson 则编译覆盖本字段
 * @param conditionJson ABAC 条件语法树 (Phase 3 结构化编辑器输入, 优先生效)
 * @param eft           allow / deny; null → allow
 * @author Yanglf
 */
public record DraftPolicyLine(
        @NotBlank String roleCode,
        @NotBlank String objCode,
        String ruleExpr,
        ConditionNode conditionJson,
        String eft
) {
    public DraftPolicyLine {
        ruleExpr = ruleExpr == null || ruleExpr.isBlank() ? "no_rule" : ruleExpr;
        eft = eft == null || eft.isBlank() ? "allow" : eft;
    }

    /** 便于无条件的旧路径构造 (与 4 参旧签名等价). */
    public DraftPolicyLine(String roleCode, String objCode, String ruleExpr, String eft) {
        this(roleCode, objCode, ruleExpr, null, eft);
    }

    /** 比对/diff/token 用规整键 (conditionJson 编译后已落到 ruleExpr). */
    public String canonical() {
        return "r:" + roleCode + "|" + objCode + "|" + ruleExpr + "|" + eft;
    }
}
