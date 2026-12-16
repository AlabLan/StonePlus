package io.github.alablan.stoneplus.ssh.core;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.DatabindContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.jsontype.impl.TypeIdResolverBase;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SshOperationConfig 多态反序列化的 {@code @type} → Class 解析器.
 * <p>
 * 维护 op name → config class 映射, 启动时由 {@link SshOperationRegistry} 注入, 新增
 * Operation 不需要修改本类. Jackson 实例化本类走无参构造 (拿不到 Spring bean), 故
 * 采用静态绑定, 通过 {@link #bindRegistry(SshOperationRegistry)} 在 Spring 入口装配.
 * <p>
 * 启动顺序: Spring 容器先实例化 {@link SshOperationRegistry} (它依赖
 * {@code List<SshOperation>}, 触发所有 Operation 创建), 再注入到 Controller / Service,
 * 后续 Jackson 反序列化时 {@link #CONFIG_TYPES} 已就绪. 若未绑定即触发反序列化, 抛
 * {@link IllegalStateException} 提示启动顺序错误.
 *
 * @author Yanglf
 */
public class SshOperationConfigTypeIdResolver extends TypeIdResolverBase {

    /** 当前生效的 op name → config class 映射. 启动后只读, 替换走整体替换 (volatile + Collections.unmodifiableMap). */
    private static volatile Map<String, Class<?>> CONFIG_TYPES = Collections.emptyMap();

    /**
     * 内部底层绑定 API: 直接替换 {@link #CONFIG_TYPES}.
     * <p>
     * 适用场景: 单元测试 / 非 Spring 环境手动注入映射.
     * <p>
     * 生产环境应使用 {@link #bindRegistry(SshOperationRegistry)}, 由 Spring 自动触发.
     *
     * @param configTypes op name → config class 映射 (允许空 map 表示清空)
     */
    public static synchronized void bind(Map<String, Class<?>> configTypes) {
        Map<String, Class<?>> copy = new LinkedHashMap<>(configTypes);
        CONFIG_TYPES = Collections.unmodifiableMap(copy);
    }

    /**
     * Spring 启动时由 {@link SshOperationRegistry} 构造器调用, 从 Registry 提取映射
     * 再委托给 {@link #bind(Map)}. 启动顺序错误时 {@link #CONFIG_TYPES} 仍为空, 反
     * 序列化走 {@link IllegalStateException} 分支.
     */
    public static void bindRegistry(SshOperationRegistry r) {
        Map<String, Class<?>> map = new LinkedHashMap<>();
        for (String name : r.names()) {
            map.put(name, r.getConfigType(name));
        }
        bind(map);
    }

    /** Jackson 无参构造. */
    public SshOperationConfigTypeIdResolver() {
        super();
    }

    @Override
    public JsonTypeInfo.Id getMechanism() {
        return JsonTypeInfo.Id.NAME;
    }

    @Override
    public JavaType typeFromId(DatabindContext context, String id) {
        Map<String, Class<?>> map = CONFIG_TYPES;
        if (map.isEmpty()) {
            throw new IllegalStateException(
                    "SshOperationConfigTypeIdResolver 未初始化 — "
                            + "请确认 SshOperationRegistry 已先于 Jackson 反序列化启动, "
                            + "或在测试中显式调用 bind(Map)");
        }
        Class<?> configType = map.get(id);
        if (configType == null) {
            throw new IllegalArgumentException(
                    "未注册的 SshOperationConfig @type: " + id
                            + ", 可选: " + map.keySet());
        }
        return context.getTypeFactory().constructType(configType);
    }

    @Override
    public String idFromValue(Object value) {
        return idFromValueAndType(value, value == null ? null : value.getClass());
    }

    @Override
    public String idFromValueAndType(Object value, Class<?> suggestedType) {
        if (value instanceof SshOperationConfig cfg) {
            // 优先查注册表: 反向 lookup (Class → op name), 命中返回 op name
            // (e.g. "checkSsh" 而不是 "CheckSshConfig")
            Class<?> actualClass = cfg.getClass();
            for (Map.Entry<String, Class<?>> e : CONFIG_TYPES.entrySet()) {
                if (e.getValue().equals(actualClass)) {
                    return e.getKey();
                }
            }
            // fallback: 注册表未配置时按类名解析, 仅在手工注入失败时兜底
            return cfg.getClass().getSimpleName();
        }
        throw new UnsupportedOperationException(
                "idFromValueAndType 未实现: value 不是 SshOperationConfig: " + value);
    }
}