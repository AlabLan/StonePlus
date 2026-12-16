package io.github.alablan.stoneplus.option;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionTypeMetaVO;
import io.github.alablan.stoneplus.option.service.OptionProviderRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OptionProviderRegistry} 单测 (SPEC_OPTION_CHANNEL §4.4) — 直接 new, 拒启路径:
 * type 重复 / 非法 (非 kebab-case) / 空 supportedFilters / 零 provider 一律拒启.
 *
 * @author Yanglf
 */
class OptionProviderRegistryTest {

    private static OptionProvider provider(String type, Set<String> filters) {
        return new OptionProvider() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public Set<String> supportedFilters() {
                return filters;
            }

            @Override
            public Object query(OptionQuery query) {
                return List.of();
            }
        };
    }

    @Test
    void rejects_empty_provider_list() {
        assertThatThrownBy(() -> new OptionProviderRegistry(List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OptionProvider bean 为空");
    }

    @Test
    void rejects_duplicate_type() {
        List<OptionProvider> beans = List.of(
                provider("host", Set.of("scope")),
                provider("host", Set.of("status")));
        assertThatThrownBy(() -> new OptionProviderRegistry(beans))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("type 重复");
    }

    @Test
    void rejects_non_kebab_type() {
        for (String bad : List.of("Host", "host_label", "HOST-LABEL", "", "-host", "host-")) {
            assertThatThrownBy(() -> new OptionProviderRegistry(
                    List.of(provider(bad, Set.of("scope")))))
                    .as("type='%s' 应拒启", bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("kebab-case");
        }
    }

    @Test
    void rejects_empty_supported_filters() {
        assertThatThrownBy(() -> new OptionProviderRegistry(
                List.of(provider("host", Set.of()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("supportedFilters 为空");
    }

    @Test
    void registers_providers_and_exposes_catalog() {
        OptionProviderRegistry registry = new OptionProviderRegistry(List.of(
                provider("host", Set.of("scope", "status")),
                provider("host-label", Set.of("keyword"))));

        assertThat(registry.getRequired("host").type()).isEqualTo("host");
        assertThatThrownBy(() -> registry.getRequired("nope"))
                .isInstanceOf(BusinessException.class);

        List<OptionTypeMetaVO> catalog = registry.catalog();
        assertThat(catalog).hasSize(2);
        assertThat(catalog.get(0).type()).isEqualTo("host");
        assertThat(catalog.get(0).supportedFilters()).containsExactlyInAnyOrder("scope", "status");
        assertThat(catalog.get(0).cap()).isEqualTo(OptionProvider.CAP);
        assertThat(catalog.get(0).keywordHint()).isNotBlank();
    }
}
