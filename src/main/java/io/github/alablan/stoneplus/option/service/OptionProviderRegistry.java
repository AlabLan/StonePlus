package io.github.alablan.stoneplus.option.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.dto.OptionTypeMetaVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@link OptionProvider} 注册表 + 启动校验 (SPEC_OPTION_CHANNEL §4.1).
 * <p>
 * 构造期 (bean 创建即校验, 早于 ApplicationRunner 的 CatalogValidator 语义同向):
 * <ul>
 *     <li>provider bean ≥1, 否则拒启</li>
 *     <li>type 非空 + kebab-case + 全局唯一, 否则拒启</li>
 *     <li>supportedFilters 非空, 否则拒启 (空白名单会让 Controller 校验逻辑失去意义)</li>
 * </ul>
 * 供 Controller 反查 provider / 渲染通道目录.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class OptionProviderRegistry {

    /** kebab-case: 小写字母开头, 段内小写字母/数字, 段间单中划线. */
    private static final Pattern KEBAB = Pattern.compile("^[a-z][a-z0-9]*(-[a-z0-9]+)*$");

    private final Map<String, OptionProvider> providers;

    public OptionProviderRegistry(List<OptionProvider> providerBeans) {
        if (providerBeans == null || providerBeans.isEmpty()) {
            throw new IllegalStateException(
                    "OptionProvider bean 为空: 通道无任何可查询类型, 拒绝启动 (SPEC_OPTION_CHANNEL §4.1)");
        }
        Map<String, OptionProvider> byType = new LinkedHashMap<>();
        List<String> sorted = new ArrayList<>(providerBeans).stream()
                .sorted(Comparator.comparing(OptionProvider::type,
                        Comparator.nullsFirst(String::compareTo)))
                .map(OptionProvider::type).toList();
        for (OptionProvider provider : providerBeans) {
            String type = provider.type();
            if (type == null || type.isBlank() || !KEBAB.matcher(type).matches()) {
                throw new IllegalStateException(
                        "OptionProvider type 非法 (须 kebab-case): '" + type
                                + "' (" + provider.getClass().getName() + "), 拒绝启动");
            }
            if (provider.supportedFilters() == null || provider.supportedFilters().isEmpty()) {
                throw new IllegalStateException(
                        "OptionProvider[" + type + "] supportedFilters 为空, 拒绝启动 "
                                + "(白名单 fail-closed 语义要求显式声明)");
            }
            if (byType.put(type, provider) != null) {
                throw new IllegalStateException(
                        "OptionProvider type 重复: '" + type + "', 拒绝启动 (现有 beans: " + sorted + ")");
            }
        }
        // LinkedHashMap 保留注册序 (Map.copyOf 不保序, 不能用于通道目录)
        this.providers = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(byType));
        log.info("[option] 引用数据通道注册完成: {} 个类型 {}", providers.size(), providers.keySet());
    }

    /** 反查 provider (不存在抛 {@code NOT_FOUND} — 通道目录里没有这个 type). */
    public OptionProvider getRequired(String type) {
        OptionProvider provider = providers.get(type);
        if (provider == null) {
            throw new BusinessException(ResultCode.NOT_FOUND,
                    "引用数据类型不存在: " + type + "; 已注册: " + providers.keySet());
        }
        return provider;
    }

    /** 通道目录 (按注册序). */
    public List<OptionTypeMetaVO> catalog() {
        return providers.values().stream()
                .map(p -> new OptionTypeMetaVO(p.type(), p.supportedFilters(),
                        OptionProvider.CAP, p.keywordHint()))
                .toList();
    }
}
