package io.github.alablan.stoneplus.permission.dto;

/**
 * 反查命中策略行 (来源角色 + 规则 + 裁决).
 *
 * @param roleCode 策略来源角色 (r: 前缀已剥)
 * @param objCode  策略上的权限点 (可能为 xxx:* 通配)
 * @param ruleExpr ABAC 规则表达式 (no_rule = 无条件)
 * @param eft      allow / deny
 * @param ruleOk   规则在当前 ctx 下求值结果 (no_rule 视为 true)
 * @param verdict  MATCH_ALLOW (生效放行来源) / MATCH_DENY (生效拒绝来源) / RULE_REJECTED (规则拦截)
 * @author Yanglf
 */
public record EffectiveMatchedPolicy(
        String roleCode,
        String objCode,
        String ruleExpr,
        String eft,
        boolean ruleOk,
        String verdict
) {
}
