package io.github.alablan.stoneplus.option.api;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;

import java.util.List;
import java.util.Map;

/**
 * 引用数据统一查询条件 (SPEC_OPTION_CHANNEL §3.2).
 * <p>
 * 语义:
 * <ul>
 *     <li>{@code keyword} — 模糊匹配 (各 provider 自定匹配列, 见各自实现注释)</li>
 *     <li>{@code ids} — 精确命中 id 集 (已选回填); 非空时<b>优先于</b> keyword/filters
 *         (provider 对 ids 实现 OR 语义即可)</li>
 *     <li>{@code page}/{@code size} — 传了任一个即分页 (响应 {@code PageResult}),
 *         都不传返回全量 {@code List} (硬上限 {@link OptionProvider#CAP}, 超限由 provider 截断)</li>
 *     <li>{@code filters} — 已由 Controller 校验 ⊆ provider.supportedFilters() 的白名单筛选</li>
 * </ul>
 *
 * @author Yanglf
 */
public record OptionQuery(
        String keyword,
        List<String> ids,
        Integer page,
        Integer size,
        Map<String, String> filters) {

    public OptionQuery {
        ids = ids == null ? List.of() : List.copyOf(ids);
        filters = filters == null ? Map.of() : Map.copyOf(filters);
    }

    /** 传了 page 或 size 即分页. */
    public boolean paged() {
        return page != null || size != null;
    }

    /** 分页页码 (缺省/非法回落 1). */
    public int pageOrDefault() {
        return page == null || page < 1 ? 1 : page;
    }

    /** 分页大小 (缺省/非法回落 10, 全局上限 500 与 {@code PageQuery} 对齐). */
    public int sizeOrDefault() {
        return size == null || size < 1 ? 10 : Math.min(size, 500);
    }

    /**
     * 统一出参塑形 (provider 收口点):
     * <ul>
     *     <li>不分页 — 全量 {@code List}, 超 {@link OptionProvider#CAP} 截断 (契约注明)</li>
     *     <li>分页 — 内存切片成 {@link PageResult} (数据面已被 CAP 约束 ≤1000, 内存排序/切片代价恒定)</li>
     * </ul>
     */
    public static Object shape(List<OptionItemVO> items, OptionQuery q) {
        if (!q.paged()) {
            return items.size() > OptionProvider.CAP
                    ? List.copyOf(items.subList(0, OptionProvider.CAP))
                    : List.copyOf(items);
        }
        int p = q.pageOrDefault();
        int s = q.sizeOrDefault();
        long total = items.size();
        int from = Math.min((p - 1) * s, items.size());
        int to = Math.min(from + s, items.size());
        long pages = (total + s - 1) / s;
        return new PageResult<>(total, p, s, pages, List.copyOf(items.subList(from, to)));
    }
}
