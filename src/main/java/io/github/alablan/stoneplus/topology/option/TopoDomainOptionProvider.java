package io.github.alablan.stoneplus.topology.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 引用数据通道 - 业务域下拉 (type=topo-domain): 归属编辑 / 批量改归属用.
 * <p>
 * attrs 空 (id→名映射不需要更多); 无"未归属"项 — 清空归属走 domainId=null.
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class TopoDomainOptionProvider implements OptionProvider {

    private final TopoDomainMapper domainMapper;

    @Override
    public String type() {
        return "topo-domain";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("keyword");
    }

    @Override
    public String keywordHint() {
        return "域名模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<TopoDomain> base = domainMapper.selectList(
                new LambdaQueryWrapper<TopoDomain>().orderByAsc(TopoDomain::getName));
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(d -> idSet.contains(d.getId())).toList();
            return OptionQuery.shape(toItems(base), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(d -> d.getName() != null && d.getName().toLowerCase().contains(keyword))
                    .toList();
        }
        return OptionQuery.shape(toItems(base), q);
    }

    private static List<OptionItemVO> toItems(List<TopoDomain> domains) {
        return domains.stream()
                .map(d -> new OptionItemVO(d.getId(), d.getName(), d.getDescription(), null, Map.of()))
                .toList();
    }
}
