package io.github.alablan.stoneplus.permission.config.aviator;

import io.github.alablan.stoneplus.permission.config.RuleFunctions;
import com.googlecode.aviator.runtime.function.AbstractFunction;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;

import java.util.Map;

/**
 * Aviator 侧 {@code ipMatch(ip, cidr)} 包装 — 逻辑全在 {@link RuleFunctions}.
 *
 * @author Yanglf
 */
public class IpMatchAviatorFunction extends AbstractFunction {

    @Override
    public String getName() {
        return "ipMatch";
    }

    @Override
    public AviatorObject call(Map<String, Object> env, AviatorObject arg1, AviatorObject arg2) {
        String ip = stringOf(arg1, env);
        String cidr = stringOf(arg2, env);
        return AviatorBoolean.valueOf(RuleFunctions.ipMatch(ip, cidr));
    }

    private String stringOf(AviatorObject arg, Map<String, Object> env) {
        Object value = arg.getValue(env);
        return value == null ? null : String.valueOf(value);
    }
}
