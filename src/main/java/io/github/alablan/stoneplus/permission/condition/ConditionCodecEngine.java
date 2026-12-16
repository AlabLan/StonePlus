package io.github.alablan.stoneplus.permission.condition;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.EvalRuleFunction;
import io.github.alablan.stoneplus.permission.ctx.AttributeDataType;
import io.github.alablan.stoneplus.permission.ctx.AttributeMeta;
import io.github.alablan.stoneplus.permission.ctx.ContextAssembler;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 条件语法树 codec (SPEC_PERMISSION_SYSTEM §Phase 3): condition_json → Aviator 表达式.
 * <p>
 * 硬约束 — 防注入与收紧:
 * <ul>
 *     <li><b>字面量化</b>: 用户值一律转义成 Aviator 字面量 (字符串单引号包裹+
 *         {@code \} {@code '} 转义), <b>绝不拼接裸值</b></li>
 *     <li><b>属性键白名单</b>: attr 必须命中 {@link ContextAssembler#declaredKeys()}
 *         (SPR AttributeProvider 声明全集), 杜绝注入任意标识符/函数名</li>
 *     <li><b>算子/函数白名单</b>: 仅 {@link ConditionOperator} /
 *         {@link ConditionFunctionKind} 枚举覆盖的形态可编译</li>
 *     <li>编译产物**预飞**: 生成后立即用 {@link EvalRuleFunction} 编译校验一次,
 *         非法表达式在保存期就报错 (CONDITION_INVALID) 而非拖到判定期</li>
 * </ul>
 *
 * @author Yanglf
 */
@Component
public class ConditionCodecEngine {

    /** 属性键形态约束 (点分层标识符). */
    private static final Pattern ATTR_KEY = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)*$");
    /** 审计/预飞日志截断. */
    private static final int EXPR_PREVIEW = 200;

    private final ContextAssembler contextAssembler;

    public ConditionCodecEngine(ContextAssembler contextAssembler) {
        this.contextAssembler = contextAssembler;
    }

    /**
     * condition_json → Aviator 表达式字符串 (不含外层 evalRule 包装).
     *
     * @throws BusinessException CONDITION_INVALID — 任何结构性/合法性错误
     */
    public String encode(ConditionNode node) {
        if (node == null) {
            throw invalid("条件节点为空");
        }
        String expression = encodeNode(node);
        // 预飞: 保存期抓出编译错误, 不让坏表达式进草稿/生效集
        try {
            com.googlecode.aviator.AviatorEvaluator.validate(expression);
        } catch (RuntimeException e) {
            throw invalid("表达式预编译失败: " + truncate(expression) + " (" + e.getMessage() + ")");
        }
        return expression;
    }

    private String encodeNode(ConditionNode node) {
        return switch (node) {
            case ConditionNode.Simple simple -> encodeSimple(simple);
            case ConditionNode.Composite composite -> encodeComposite(composite);
            case ConditionNode.FunctionCall call -> encodeFunction(call);
        };
    }

    private String encodeSimple(ConditionNode.Simple simple) {
        String attr = requireAttr(simple.attr());
        if (simple.operator() == null) {
            throw invalid("算子为空 (attr=" + attr + ")");
        }
        Object value = simple.value();
        if (value == null) {
            throw invalid("比较值不能为空 (attr=" + attr + ")");
        }
        ConditionOperator op = simple.operator();
        return switch (op) {
            case EQ -> attr + " == " + literal(value);
            case NE -> attr + " != " + literal(value);
            case GT -> attr + " > " + numericLiteral(value, op);
            case GE -> attr + " >= " + numericLiteral(value, op);
            case LT -> attr + " < " + numericLiteral(value, op);
            case LE -> attr + " <= " + numericLiteral(value, op);
            case IN -> encodeIn(attr, value);
            case CONTAINS -> "string.contains(" + attr + ", " + stringLiteral(value) + ")";
            case STARTS_WITH -> "string.startsWith(" + attr + ", " + stringLiteral(value) + ")";
            case ENDS_WITH -> "string.endsWith(" + attr + ", " + stringLiteral(value) + ")";
        };
    }

    private String encodeIn(String attr, Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw invalid("IN 算子的比较值必须是非空数组 (attr=" + attr + ")");
        }
        if (list.size() > 100) {
            throw invalid("IN 数组元素过多 (上限 100, attr=" + attr + ")");
        }
        String joined = list.stream()
                .map(this::literal)
                .collect(Collectors.joining(", "));
        return "include(seq.list(" + joined + "), " + attr + ")";
    }

    private String encodeComposite(ConditionNode.Composite composite) {
        if (composite.logic() == null) {
            throw invalid("组合节点 logic 为空 (仅 AND/OR)");
        }
        List<ConditionNode> children = composite.children();
        if (children == null || children.isEmpty()) {
            throw invalid("组合节点 children 不能为空");
        }
        String joiner = switch (composite.logic()) {
            case AND -> " && ";
            case OR -> " || ";
        };
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) {
                sb.append(joiner);
            }
            ConditionNode child = children.get(i);
            if (child == null) {
                throw invalid("组合节点含空子节点");
            }
            sb.append(encodeNode(child));
        }
        return sb.append(')').toString();
    }

    private String encodeFunction(ConditionNode.FunctionCall call) {
        if (call.function() == null) {
            throw invalid("函数名为空");
        }
        String attr = requireAttr(call.attr());
        ConditionFunctionKind kind = call.function();
        requireFunctionArg(kind, call.a(), "a");
        if (kind.valueArgCount() == 2) {
            requireFunctionArg(kind, call.b(), "b");
            return kind.aviatorName() + "(" + attr + ", " + stringLiteral(call.a())
                    + ", " + stringLiteral(call.b()) + ")";
        }
        return kind.aviatorName() + "(" + attr + ", " + stringLiteral(call.a()) + ")";
    }

    private void requireFunctionArg(ConditionFunctionKind kind, String value, String name) {
        if (value == null || value.isBlank()) {
            throw invalid("函数 " + kind.aviatorName() + " 缺少参数 " + name);
        }
    }

    // ============ 字面量 (防注入核心) ============

    /**
     * 值字面量化: String → 单引号 + 转义; Number/Boolean → 原样;
     * 其他类型一律 CONDITION_INVALID (不猜测语义, 杜绝越权转换).
     */
    public String literal(Object value) {
        if (value instanceof String s) {
            return stringLiteral(s);
        }
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof Integer || value instanceof Long) {
            return String.valueOf(value);
        }
        if (value instanceof Double || value instanceof Float || value instanceof java.math.BigDecimal) {
            return String.valueOf(value);
        }
        throw invalid("不支持的比较值类型: " + value.getClass().getSimpleName()
                + " (仅 String / Number / Boolean / 数组)");
    }

    private String numericLiteral(Object value, ConditionOperator op) {
        if (!(value instanceof Number)) {
            throw invalid("算子 " + op + " 的比较值必须是数字");
        }
        return String.valueOf(value);
    }

    /** 字符串感的值 → 字面量 (非 String 拒绝, 不猜测语义). */
    private String stringLiteral(Object value) {
        if (!(value instanceof String s)) {
            throw invalid("该算子/函数的比较值必须是字符串: "
                    + (value == null ? "null" : value.getClass().getSimpleName()));
        }
        return stringLiteral(s);
    }

    /**
     * 字符串字面量: 单引号包裹, 仅转义 {@code \} 与 {@code '} —
     * Aviator 单引号字符串仅识别这两个转义, 其余字符原样, 无注入面.
     */
    public String stringLiteral(String value) {
        String escaped = value.replace("\\", "\\\\").replace("'", "\\'");
        return "'" + escaped + "'";
    }

    private String requireAttr(String attr) {
        if (attr == null || attr.isBlank()) {
            throw invalid("属性键为空");
        }
        String key = attr.trim();
        if (!ATTR_KEY.matcher(key).matches()) {
            throw invalid("属性键形态非法: " + key);
        }
        Set<String> declared = contextAssembler.declaredKeys();
        if (!declared.contains(key)) {
            throw invalid("属性键不在声明白名单内: " + key
                    + " (合法键见 /admin/permission/attributes/metadata)");
        }
        return key;
    }

    // ============ 元数据 (GET /attributes/metadata 契约) ============

    /** 数据类型 → 可用算子白名单. */
    public static Map<String, List<String>> operatorsByType() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (AttributeDataType type : AttributeDataType.values()) {
            map.put(type.name(), java.util.Arrays.stream(ConditionOperator.values())
                    .filter(op -> op.applicableTo(type))
                    .map(Enum::name)
                    .toList());
        }
        return Map.copyOf(map);
    }

    /** 函数白名单元数据. */
    public static List<FunctionMeta> functionMetas() {
        return java.util.Arrays.stream(ConditionFunctionKind.values())
                .map(k -> new FunctionMeta(k.aviatorName(), k.signature(), k.description(), k.valueArgCount()))
                .toList();
    }

    /** 属性元数据 (+数据类型, 前端按类型过滤算子). */
    public List<AttributeMeta> attributeMetas() {
        return contextAssembler.allMetas();
    }

    private BusinessException invalid(String detail) {
        return new BusinessException(ResultCode.CONDITION_INVALID,
                ResultCode.CONDITION_INVALID.getMessage() + ": " + detail);
    }

    private String truncate(String expr) {
        return expr.length() <= EXPR_PREVIEW ? expr : expr.substring(0, EXPR_PREVIEW) + "...";
    }

    /** 函数元数据 (/attributes/metadata). */
    public record FunctionMeta(String name, String signature, String description, int valueArgCount) {
    }
}
