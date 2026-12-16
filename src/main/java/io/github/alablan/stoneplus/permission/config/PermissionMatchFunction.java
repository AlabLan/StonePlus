package io.github.alablan.stoneplus.permission.config;

import org.casbin.jcasbin.util.function.CustomFunction;
import com.googlecode.aviator.runtime.function.FunctionUtils;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;

import java.util.Map;

/**
 * {@code permMatch(reqObj, policyObj)} 自定义函数 (SPEC_PERMISSION_SYSTEM §2 D6).
 * <p>
 * 纯函数, 独立可测:
 * <ol>
 *     <li>{@code policyObj == "*"} → true (全局通配)</li>
 *     <li>{@code policyObj == reqObj} → true (精确匹配)</li>
 *     <li>{@code policyObj} 以 {@code :*} 结尾且 {@code reqObj} 以前缀开头 → true (尾通配)</li>
 *     <li>否则 false</li>
 * </ol>
 *
 * @author Yanglf
 */
public class PermissionMatchFunction extends CustomFunction {

    @Override
    public String getName() {
        return "permMatch";
    }

    @Override
    public AviatorObject call(Map<String, Object> env, AviatorObject arg1, AviatorObject arg2) {
        String reqObj = FunctionUtils.getStringValue(arg1, env);
        String policyObj = FunctionUtils.getStringValue(arg2, env);
        return AviatorBoolean.valueOf(matches(reqObj, policyObj));
    }

    /** 纯 Java 判定入口 (单测直接调). */
    public static boolean matches(String reqObj, String policyObj) {
        if (policyObj == null || reqObj == null) {
            return false;
        }
        if ("*".equals(policyObj) || policyObj.equals(reqObj)) {
            return true;
        }
        if (policyObj.endsWith(":*")) {
            String prefix = policyObj.substring(0, policyObj.length() - 2);
            return reqObj.startsWith(prefix + ":");
        }
        return false;
    }
}
