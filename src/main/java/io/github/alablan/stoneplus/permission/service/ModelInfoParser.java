package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.ModelInfoVO;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * model.conf 解析器 (Policy Inspector PV3 — 模型驱动列的唯一真相源).
 * <p>
 * 纯函数: 按 {@code [section]} 切分 + 首个 {@code =} 拆 key/value +
 * value 逗号拆 token; {@code #} 注释行与空行跳过, 未知 section 忽略.
 * 必需节缺失 <b>fail-closed</b> (抛 {@link IllegalStateException}) —
 * 接口 500 好过按错模型渲染 (SPEC §7 风险表).
 *
 * @author Yanglf
 */
public final class ModelInfoParser {

    /** 注册的自定义函数图例 (与 CasbinEnforcerHolder.buildEnforcer 的 addFunction 同步维护). */
    private static final List<ModelInfoVO.FunctionInfo> FUNCTION_LEGEND = List.of(
            new ModelInfoVO.FunctionInfo("permMatch", "permMatch(r.obj, p.obj)",
                    "权限点匹配: 精确命中 / 尾通配 xxx:* / 全局 *"),
            new ModelInfoVO.FunctionInfo("evalRule", "evalRule(p.rule, r.ctx)",
                    "ABAC 条件求值 (Aviator 表达式; 异常 fail-closed 拒绝)"));

    private ModelInfoParser() {
    }

    /**
     * 解析 model.conf 全文.
     *
     * @param modelText 模型原文
     * @return 结构化模型信息
     * @throws IllegalStateException 必需节缺失 (request/policy definition, effect, matchers)
     */
    public static ModelInfoVO parse(String modelText) {
        // section -> (key -> value), 保序
        Map<String, Map<String, String>> sections = new LinkedHashMap<>();
        String section = null;
        for (String rawLine : modelText.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim();
                sections.putIfAbsent(section, new LinkedHashMap<>());
                continue;
            }
            if (section == null) {
                continue; // 无名 section 前的游离行, 忽略
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                continue;
            }
            sections.get(section).putIfAbsent(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }

        String requestValue = require(sections, "request_definition", "r");
        String policyValue = require(sections, "policy_definition", "p");
        String policyEffect = require(sections, "policy_effect", "e");
        String matchers = require(sections, "matchers", "m");
        // role_definition 可选 (无继承需求的模型可省)
        Map<String, String> roleSection = sections.get("role_definition");
        String roleValue = roleSection == null ? null : roleSection.get("g");

        return new ModelInfoVO(
                modelText,
                definitionOf("r", requestValue),
                tokensOf(requestValue),
                definitionOf("p", policyValue),
                tokensOf(policyValue),
                roleValue == null ? null : definitionOf("g", roleValue),
                roleValue == null ? List.of() : tokensOf(roleValue),
                policyEffect,
                matchers,
                FUNCTION_LEGEND);
    }

    private static String require(Map<String, Map<String, String>> sections, String section, String key) {
        Map<String, String> entries = sections.get(section);
        String value = entries == null ? null : entries.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("casbin model 解析失败: [" + section + "] 缺少 " + key);
        }
        return value;
    }

    /** key + " = " + value (definition 行规整回显). */
    private static String definitionOf(String key, String value) {
        return key + " = " + value;
    }

    /** value 按逗号拆 token, 去空白. */
    private static List<String> tokensOf(String value) {
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(t -> !t.isEmpty())
                .toList();
    }
}
