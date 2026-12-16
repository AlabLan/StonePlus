package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * Casbin 模型信息 (Policy Inspector PV3 — GET /admin/permission/policy-view 的 model 段).
 * <p>
 * 模型是列定义的<b>唯一真相源</b>: 模型拆为 token 数组下发, 前端列序即 token 序.
 * 定义行回带规整原文 (key + " = " + value), 供分区标题栏展示.
 *
 * @author Yanglf
 */
public record ModelInfoVO(
        /** model.conf 原文. */
        String raw,
        /** 如 "r = sub, obj, ctx" (规整为单空格). */
        String requestDefinition,
        List<String> requestTokens,
        String policyDefinition,
        /** 如 ["sub","obj","rule","eft"] — 策略表格的列定义. */
        List<String> policyTokens,
        /** 如 "g = _, _"; 模型无 [role_definition] 时为 null. */
        String roleDefinition,
        List<String> roleTokens,
        /** [policy_effect] 的 e 表达式. */
        String policyEffect,
        /** [matchers] 的 m 表达式. */
        String matchers,
        /** 注册的自定义函数图例 (permMatch / evalRule). */
        List<FunctionInfo> functions
) {
    /** 自定义函数图例条目. */
    public record FunctionInfo(String name, String argHint, String description) {
    }
}
