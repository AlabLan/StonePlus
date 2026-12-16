package io.github.alablan.stoneplus.permission.ctx;

import io.github.alablan.stoneplus.user.entity.User;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户静态属性维度 (user.*): id / username / email / phone / status.
 * <p>
 * v3: {@code user.role} 属性随 user.role 列一并退役 (多角色无法用单值表达,
 * 角色相关诉求走策略点/组授权而非属性条件).
 * <p>
 * 值来自 {@link AttributeCollectContext#user()} (调用方已按目标用户加载);
 * 无目标用户 (ROLE 目标仿真) 时本维度为空.
 *
 * @author Yanglf
 */
@Component
public class UserStaticAttributeProvider implements AttributeProvider {

    private static final List<AttributeMeta> METAS = List.of(
            new AttributeMeta("user.id", "用户ID", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.USER),
            new AttributeMeta("user.username", "用户名", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.USER),
            new AttributeMeta("user.email", "邮箱", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.USER),
            new AttributeMeta("user.phone", "手机号", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.USER),
            new AttributeMeta("user.status", "用户状态", AttributeDataType.STRING,
                    AttributeUiComponent.SELECT, AttributeDimension.USER));

    @Override
    public List<AttributeMeta> declare() {
        return METAS;
    }

    @Override
    public Map<String, Object> collect(AttributeCollectContext context) {
        User user = context == null ? null : context.user();
        if (user == null) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        putIfNotNull(out, "user.id", user.getId());
        putIfNotNull(out, "user.username", user.getUsername());
        putIfNotNull(out, "user.email", user.getEmail());
        putIfNotNull(out, "user.phone", user.getPhone());
        if (user.getStatus() != null) {
            out.put("user.status", user.getStatus().name());
        }
        return out;
    }

    private void putIfNotNull(Map<String, Object> out, String key, Object value) {
        if (value != null) {
            out.put(key, value);
        }
    }
}
