package io.github.alablan.stoneplus.permission.ctx;

import io.github.alablan.stoneplus.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 上下文装配器 (SPEC_PERMISSION_SYSTEM §Phase 3): 三维属性 + ctxOverride 合并.
 * <p>
 * 合并次序 (后者优先级高):
 * <ol>
 *     <li>USER + ENV_RAW 维度采集值</li>
 *     <li>ctxOverride 覆盖键 (扁平 {@code "env.ip"} 或嵌套 Map 均可)</li>
 *     <li>ENV_COMPUTED 维度按<b>覆盖后的</b> env.timestamp 派生 —
 *         但 override 显式给出的派生键 (如 env.hourOfDay) 仍以 override 为准</li>
 * </ol>
 * 输出为<b>嵌套 Map</b> ({@code {"user":{"role":"ADMIN"},"env":{"ip":"..."}}}),
 * Aviator 侧可直接 {@code user.role / env.ip} 导航.
 *
 * @author Yanglf
 */
@Component
public class ContextAssembler {

    private final List<AttributeProvider> providers;
    private final EnvComputedAttributeProvider computedProvider;
    private final List<AttributeMeta> allMetas;

    public ContextAssembler(List<AttributeProvider> providers,
                            EnvComputedAttributeProvider computedProvider) {
        this.computedProvider = computedProvider;
        List<AttributeProvider> ordered = new ArrayList<>(providers);
        ordered.sort((a, b) -> Boolean.compare(
                a instanceof EnvComputedAttributeProvider, b instanceof EnvComputedAttributeProvider));
        this.providers = List.copyOf(ordered);
        List<AttributeMeta> metas = new ArrayList<>();
        for (AttributeProvider provider : this.providers) {
            metas.addAll(provider.declare());
        }
        this.allMetas = List.copyOf(metas);
    }

    /** 全部已声明属性元数据 (/attributes/metadata 数据源). */
    public List<AttributeMeta> allMetas() {
        return allMetas;
    }

    /** 合法左值键全集 (ConditionCodecEngine 校验 attr 用). */
    public Set<String> declaredKeys() {
        Set<String> keys = new LinkedHashSet<>();
        for (AttributeMeta meta : allMetas) {
            keys.add(meta.key());
        }
        return keys;
    }

    /**
     * 装配判定上下文.
     *
     * @param user      目标用户 (ROLE 仿真传 null)
     * @param request   当前 HTTP 请求 (无请求上下文传 null)
     * @param overrides 仿真覆盖键 (null 视为空)
     * @return 嵌套 Map, 可直接作 casbin r.ctx / Aviator env
     */
    public Map<String, Object> assemble(User user, HttpServletRequest request,
                                        Map<String, Object> overrides) {
        AttributeCollectContext context = new AttributeCollectContext(user, request);
        Map<String, Object> flat = new LinkedHashMap<>();
        // 1) USER + ENV_RAW (computed provider 这里跳过, 由第 3 步按覆盖后时间戳算)
        for (AttributeProvider provider : providers) {
            if (provider instanceof EnvComputedAttributeProvider) {
                continue;
            }
            flat.putAll(provider.collect(context));
        }
        // 2) ctxOverride (扁平化后合并)
        Set<String> overrideKeys = new LinkedHashSet<>();
        if (overrides != null) {
            Map<String, Object> flatOverrides = new LinkedHashMap<>();
            flatten(null, overrides, flatOverrides);
            flatOverrides.forEach((k, v) -> {
                flat.put(k, v);
                overrideKeys.add(k);
            });
        }
        // 3) ENV_COMPUTED 按覆盖后时间戳派生; override 显式键不被派生值覆盖
        long timestamp = toLongOrDefault(flat.get("env.timestamp"), System.currentTimeMillis());
        Map<String, Object> computed = computedProvider.compute(timestamp);
        for (Map.Entry<String, Object> e : computed.entrySet()) {
            if (!overrideKeys.contains(e.getKey())) {
                flat.put(e.getKey(), e.getValue());
            }
        }
        // 4) 扁平 → 嵌套
        Map<String, Object> nested = new LinkedHashMap<>();
        flat.forEach((k, v) -> putNested(nested, k, v));
        return nested;
    }

    private long toLongOrDefault(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return fallback;
    }

    /** 把嵌套 Map override 拍平成点分层扁平键. */
    @SuppressWarnings("unchecked")
    private void flatten(String prefix, Map<String, Object> map, Map<String, Object> out) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String key = prefix == null ? e.getKey() : prefix + "." + e.getKey();
            Object value = e.getValue();
            if (value instanceof Map<?, ?> nested && !nested.isEmpty()) {
                flatten(key, (Map<String, Object>) nested, out);
            } else {
                out.put(key, value);
            }
        }
    }

    /** 扁平键写入嵌套 Map. */
    @SuppressWarnings("unchecked")
    private void putNested(Map<String, Object> root, String key, Object value) {
        String[] segments = key.split("\\.");
        Map<String, Object> cursor = root;
        for (int i = 0; i < segments.length - 1; i++) {
            cursor = (Map<String, Object>) cursor.computeIfAbsent(
                    segments[i], k -> new LinkedHashMap<String, Object>());
        }
        cursor.put(segments[segments.length - 1], value);
    }
}
