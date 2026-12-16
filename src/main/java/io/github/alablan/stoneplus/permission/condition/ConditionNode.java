package io.github.alablan.stoneplus.permission.condition;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.List;

/**
 * ABAC 条件语法树节点 (SPEC_PERMISSION_SYSTEM §Phase 3, condition_json 输入契约).
 * <p>
 * 三类节点 (Jackson 多态, 判别字段 {@code type}):
 * <ul>
 *     <li>{@link Simple} — 属性二元比较 ({@code user.role == 'ADMIN'})</li>
 *     <li>{@link Composite} — AND/OR 嵌套组合</li>
 *     <li>{@link FunctionCall} — 函数调用 ({@code ipMatch(env.ip, '10.0.0.0/8')})</li>
 * </ul>
 * 前端<b>只能</b>用结构化编辑器产出本语法树, 禁自由文本 — 由
 * {@link ConditionCodecEngine} 编译成 Aviator 表达式, 用户值一律字面量化转义.
 *
 * @author Yanglf
 */
// 序列化自动注入 "type" 判别字段 (As.PROPERTY 默认); type() 方法本身 @JsonIgnore 防重复输出.
// 反序列化按 "type" 判别分流到三个 record 子类型.
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ConditionNode.Simple.class, name = "SIMPLE"),
        @JsonSubTypes.Type(value = ConditionNode.Composite.class, name = "COMPOSITE"),
        @JsonSubTypes.Type(value = ConditionNode.FunctionCall.class, name = "FUNCTION")
})
public sealed interface ConditionNode {

    @JsonIgnore
    String type();

    /** 属性二元比较节点. value 只允许 String / Number / Boolean / List<String|Number|Boolean>(IN). */
    record Simple(
            @JsonProperty("attr") String attr,
            @JsonProperty("operator") ConditionOperator operator,
            @JsonProperty("value") Object value
    ) implements ConditionNode {
        @Override
        public String type() {
            return "SIMPLE";
        }
    }

    /** AND/OR 组合节点, 子节点可再嵌套. */
    record Composite(
            @JsonProperty("logic") Logic logic,
            @JsonProperty("children") List<ConditionNode> children
    ) implements ConditionNode {
        @Override
        public String type() {
            return "COMPOSITE";
        }

        public enum Logic {
            AND, OR
        }
    }

    /**
     * 函数调用节点:
     * ipMatch(attr, a) / timeBetween(attr, a, b) / dateBetween(attr, a, b).
     * a/b 为字符串字面量参数 (cidr / HH:mm[:ss] / ISO 日期).
     */
    record FunctionCall(
            @JsonProperty("function") ConditionFunctionKind function,
            @JsonProperty("attr") String attr,
            @JsonProperty("a") String a,
            @JsonProperty("b") String b
    ) implements ConditionNode {
        @Override
        public String type() {
            return "FUNCTION";
        }
    }
}
