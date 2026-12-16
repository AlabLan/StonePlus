package io.github.alablan.stoneplus.permission.config;

import io.github.alablan.stoneplus.permission.config.aviator.DateBetweenAviatorFunction;
import io.github.alablan.stoneplus.permission.config.aviator.IpMatchAviatorFunction;
import io.github.alablan.stoneplus.permission.config.aviator.TimeBetweenAviatorFunction;
import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.runtime.function.FunctionUtils;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;
import lombok.extern.slf4j.Slf4j;
import org.casbin.jcasbin.util.function.CustomFunction;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code evalRule(rule, ctx)} ABAC 条件函数 (SPEC_PERMISSION_SYSTEM §2 D11).
 * <p>
 * Phase 3 全量实现 — Aviator 表达式求值, 硬约束 (同类企业级权限库三宗罪修复):
 * <ol>
 *     <li><b>编译缓存</b>: {@link ConcurrentHashMap} 按表达式串缓存编译产物,
 *         {@code expr.execute(ctx)} 每次执行 — 杜绝逐请求重新编译</li>
 *     <li><b>严格布尔</b>: 求值结果必须恰好是 {@code Boolean}, 非 Boolean
 *         (含"非空字符串"等一切越权转换) 一律 false</li>
 *     <li><b>fail-closed</b>: 编译/求值任何异常 → false + ERROR 日志;
 *         单次求值超 {@value #SLOW_EVAL_WARN_MS}ms → WARN</li>
 * </ol>
 * 自定义函数 (最小实用集, 逻辑见 {@link RuleFunctions}):
 * {@code ipMatch(ip,cidr)} / {@code timeBetween(now,start,end)} /
 * {@code dateBetween(now,start,end)}, 静态块一次性注册进 Aviator 全局函数表.
 *
 * @author Yanglf
 */
@Slf4j
public class EvalRuleFunction extends CustomFunction {

    /** 单次求值慢日志阈值 (ms). */
    public static final long SLOW_EVAL_WARN_MS = 50;

    /** 表达式编译缓存 (策略量级小, 无界可接受; 规则唯一性由草稿唯一性强校验保证). */
    private static final ConcurrentHashMap<String, Expression> COMPILED = new ConcurrentHashMap<>();

    static {
        AviatorEvaluator.addFunction(new IpMatchAviatorFunction());
        AviatorEvaluator.addFunction(new TimeBetweenAviatorFunction());
        AviatorEvaluator.addFunction(new DateBetweenAviatorFunction());
    }

    @Override
    public String getName() {
        return "evalRule";
    }

    @Override
    public AviatorObject call(Map<String, Object> env, AviatorObject arg1, AviatorObject arg2) {
        String rule = FunctionUtils.getStringValue(arg1, env);
        Object ctxValue = arg2.getValue(env);
        @SuppressWarnings("unchecked")
        Map<String, Object> ctx = ctxValue instanceof Map ? (Map<String, Object>) ctxValue : Map.of();
        return AviatorBoolean.valueOf(evaluate(rule, ctx));
    }

    /**
     * 规则求值统一入口 (仿真反查 / 单测直接调).
     *
     * @return 严格布尔结果; 任何异常 / 非 Boolean 结果 → false
     */
    public static boolean evaluate(String rule, Map<String, Object> ctx) {
        if (rule == null || rule.isBlank()) {
            return true; // 与 matcher 的 no_rule 短路语义一致: 无条件视为通过
        }
        Expression expression = compile(rule);
        if (expression == null) {
            return false; // 编译失败已记 ERROR
        }
        Map<String, Object> env = ctx == null ? Map.of() : ctx;
        long startNs = System.nanoTime();
        Object result;
        try {
            result = expression.execute(env);
        } catch (RuntimeException e) {
            log.error("[permission][evalRule] 求值异常, fail-closed. rule={} err={}", rule, e.getMessage());
            return false;
        } finally {
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000;
            if (elapsedMs > SLOW_EVAL_WARN_MS) {
                log.warn("[permission][evalRule] 慢求值 {}ms, rule={}", elapsedMs, rule);
            }
        }
        if (!Boolean.class.isInstance(result)) {
            log.error("[permission][evalRule] 结果非 Boolean (实际={}), 按拒绝处理. rule={}",
                    result == null ? "null" : result.getClass().getSimpleName(), rule);
            return false;
        }
        return (Boolean) result;
    }

    /** 编译并缓存 (重复表达式零重复编译); 编译失败记 ERROR 返回 null. */
    private static Expression compile(String rule) {
        // computeIfAbsent 映射函数返回 null → 不缓存, 直接返回 null (编译失败的表达式不入缓存)
        return COMPILED.computeIfAbsent(rule, r -> {
            try {
                return AviatorEvaluator.compile(r, false);
            } catch (RuntimeException e) {
                log.error("[permission][evalRule] 编译失败. rule={} err={}", r, e.getMessage());
                return null;
            }
        });
    }

    /** 单测探针: 当前缓存大小. */
    public static int compiledCacheSize() {
        return COMPILED.size();
    }

    /** 单测/维护用: 清编译缓存. */
    public static void clearCompiledCache() {
        COMPILED.clear();
    }
}
