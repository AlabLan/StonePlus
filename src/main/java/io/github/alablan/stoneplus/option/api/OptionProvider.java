package io.github.alablan.stoneplus.option.api;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;

import java.util.List;
import java.util.Set;

/**
 * 引用数据 (options) 查询 SPI (SPEC_OPTION_CHANNEL §4).
 * <p>
 * 通道物理唯一: 每个域的引用数据 = 实现一个 {@code OptionProvider} (注册成 Spring bean),
 * 权限 (option:read) / 前端通道目录自动生效; <b>禁止再造域内 dict/list 轻接口</b>.
 * <p>
 * 实现约束:
 * <ul>
 *     <li>{@link #type()} 全局唯一 kebab-case (启动校验, 见 {@code OptionProviderRegistry})</li>
 *     <li>{@link #supportedFilters()} 非空 — Controller 白名单校验的唯一依据;
 *         声明之外的 query 参数一律 400</li>
 *     <li>{@link #query(OptionQuery)} 返回 {@code List<OptionItemVO>} (全量) 或
 *         {@code PageResult<OptionItemVO>} (分页); 推荐以 {@code OptionQuery.shape(...)} 收口</li>
 *     <li><b>字段白名单 fail-closed</b>: 逐字段显式构造 {@link OptionItemVO},
 *         禁止 map 方式全量拷贝实体/VO</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface OptionProvider {

    /** 全量 (不分页) 响应硬上限, 超限由 provider 截断 (契约注明). */
    int CAP = 1000;

    /** 域标识, kebab-case (如 {@code host} / {@code host-label}). */
    String type();

    /** 支持的过滤器名集合 (非空); Controller 对声明之外的参数 400. */
    Set<String> supportedFilters();

    /** keyword 匹配列提示 (通道目录展示用). */
    default String keywordHint() {
        return "keyword";
    }

    /**
     * 执行查询.
     *
     * @param query 已校验的统一查询条件 (filters ⊆ supportedFilters)
     * @return {@code List<OptionItemVO>} 或 {@code PageResult<OptionItemVO>}
     */
    Object query(OptionQuery query);
}
