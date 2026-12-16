package io.github.alablan.stoneplus.option.controller;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionTypeMetaVO;
import io.github.alablan.stoneplus.option.service.OptionProviderRegistry;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 引用数据统一查询通道 (SPEC_OPTION_CHANNEL §3).
 * <p>
 * 任何岗位角色 (经 BASE 继承 {@code option:read}) 无需额外配置即可查询全部引用数据;
 * 域管理数据 (全字段明细) 仍走各域 page/get, 权限点 {@code *:view} 不变.
 * <p>
 * 固定键: {@code keyword} / {@code ids} (重复参数, 已选回填, 优先于 keyword/filters) /
 * {@code page} / {@code size} (传了任一个即分页); 其余 query 参数进入 filters,
 * 必须命中 provider 声明的 supportedFilters, 否则 {@code BAD_REQUEST(10_000)}.
 * <p>
 * 错误码说明: {@code ResultCode} 无 {@code PARAM_INVALID}/{@code BUSINESS_ERROR} 枚举项,
 * 按 SPEC §3.2 备注"实施时以 enum 为准"使用最接近语义的 {@link ResultCode#BAD_REQUEST};
 * 响应形态遵循仓库既有约定 (HTTP 200 + body code=10_000, 见 GlobalExceptionHandler).
 *
 * @author Yanglf
 */
@Tag(name = "引用数据")
@RestController
@RequestMapping("/options")
@RequiredArgsConstructor
@RequiresPermission("option:read")
public class OptionController {

    /** 固定键 — 其余 query 参数一律进 filters. */
    private static final Set<String> FIXED_KEYS = Set.of("keyword", "ids", "page", "size");

    private final OptionProviderRegistry registry;

    @Operation(summary = "引用数据通道目录 (已注册 type + 各自 supportedFilters + cap)")
    @GetMapping
    public Result<List<OptionTypeMetaVO>> catalog() {
        return Result.ok(registry.catalog());
    }

    @Operation(summary = "引用数据查询 (type = kebab-case 域标识; 分页/全量见 SPEC §3.2)",
            description = """
                    - keyword: 模糊匹配 (各 type 匹配列见目录 keywordHint)
                    - ids: 重复参数 (?ids=a&ids=b), 精确命中 id 集, 优先于 keyword/filters
                    - page/size: 传了任一个即分页 (PageResult), 都不传返回全量 List (硬上限 1000)
                    - 其余参数即过滤器, 须命中该 type 的 supportedFilters, 否则 400
                    """)
    @GetMapping("/{type}")
    public Result<Object> query(@PathVariable String type,
                                @RequestParam(required = false) MultiValueMap<String, String> params) {
        OptionProvider provider = registry.getRequired(type);
        Map<String, List<String>> all = params == null ? Map.of() : params;

        String keyword = first(all, "keyword");
        List<String> ids = parseIds(all.get("ids"));
        Integer page = parsePositiveInt(first(all, "page"), "page");
        Integer size = parsePositiveInt(first(all, "size"), "size");

        Map<String, String> filters = all.entrySet().stream()
                .filter(e -> !FIXED_KEYS.contains(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> e.getValue() == null || e.getValue().isEmpty() ? null : e.getValue().get(0),
                        (a, b) -> a, java.util.LinkedHashMap::new));
        Set<String> unsupported = new LinkedHashSet<>(filters.keySet());
        unsupported.removeAll(provider.supportedFilters());
        if (!unsupported.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "type=" + type + " 不支持的筛选参数: " + unsupported
                            + "; 支持: " + provider.supportedFilters());
        }

        return Result.ok(provider.query(new OptionQuery(keyword, ids, page, size, filters)));
    }

    private static String first(Map<String, List<String>> all, String key) {
        List<String> values = all.get(key);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    /** ids: 重复参数收集, 兼容逗号分隔单值. */
    private static List<String> parseIds(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (String item : raw) {
            if (item == null) {
                continue;
            }
            for (String part : item.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    ids.add(trimmed);
                }
            }
        }
        return ids;
    }

    private static Integer parsePositiveInt(String raw, String name) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                throw new BusinessException(ResultCode.BAD_REQUEST, name + " 必须为正整数: " + raw);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, name + " 必须为整数: " + raw);
        }
    }
}
