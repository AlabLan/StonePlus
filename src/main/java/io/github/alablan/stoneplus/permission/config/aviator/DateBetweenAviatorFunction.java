package io.github.alablan.stoneplus.permission.config.aviator;

import io.github.alablan.stoneplus.permission.config.RuleFunctions;
import com.googlecode.aviator.runtime.function.AbstractFunction;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;

import java.util.Map;

/**
 * Aviator 侧 {@code dateBetween(now, start, end)} 包装 — 逻辑全在 {@link RuleFunctions}.
 *
 * @author Yanglf
 */
public class DateBetweenAviatorFunction extends AbstractFunction {

    @Override
    public String getName() {
        return "dateBetween";
    }

    @Override
    public AviatorObject call(Map<String, Object> env, AviatorObject arg1,
                              AviatorObject arg2, AviatorObject arg3) {
        Object now = arg1.getValue(env);
        String start = stringOf(arg2, env);
        String end = stringOf(arg3, env);
        return AviatorBoolean.valueOf(RuleFunctions.dateBetween(now, start, end));
    }

    private String stringOf(AviatorObject arg, Map<String, Object> env) {
        Object value = arg.getValue(env);
        return value == null ? null : String.valueOf(value);
    }
}
