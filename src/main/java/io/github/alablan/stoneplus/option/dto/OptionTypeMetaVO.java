package io.github.alablan.stoneplus.option.dto;

import java.util.Set;

/**
 * 通道目录行 (SPEC_OPTION_CHANNEL §3.1 {@code GET /options}) — 调试/前端契约用.
 *
 * @param type             域标识 (kebab-case)
 * @param supportedFilters 该类型支持的过滤器名集合
 * @param cap              全量响应硬上限
 * @param keywordHint      keyword 匹配列提示
 * @author Yanglf
 */
public record OptionTypeMetaVO(
        String type,
        Set<String> supportedFilters,
        int cap,
        String keywordHint) {

    public OptionTypeMetaVO {
        supportedFilters = supportedFilters == null ? Set.of() : Set.copyOf(supportedFilters);
    }
}
