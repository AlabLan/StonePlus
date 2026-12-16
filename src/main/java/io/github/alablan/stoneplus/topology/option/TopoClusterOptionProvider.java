package io.github.alablan.stoneplus.topology.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.topology.entity.TopoCluster;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.mapper.TopoClusterMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 引用数据通道 - 集群下拉 (type=topo-cluster): 绑定弹窗选集群 / 发版目标选择用.
 * <p>
 * attrs 白名单 fail-closed: 仅 env (id→名映射不需要更多).
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class TopoClusterOptionProvider implements OptionProvider {

    private final TopoClusterMapper clusterMapper;
    private final TopoDomainMapper domainMapper;

    @Override
    public String type() {
        return "topo-cluster";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("keyword");
    }

    @Override
    public String keywordHint() {
        return "集群名模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<TopoCluster> base = clusterMapper.selectList(
                new LambdaQueryWrapper<TopoCluster>().orderByAsc(TopoCluster::getName));
        Map<String, String> domainNames = domainMapper.selectList(null).stream()
                .collect(Collectors.toMap(TopoDomain::getId, TopoDomain::getName, (a, b) -> a));
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(c -> idSet.contains(c.getId())).toList();
            return OptionQuery.shape(toItems(base, domainNames), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(c -> c.getName() != null && c.getName().toLowerCase().contains(keyword))
                    .toList();
        }
        return OptionQuery.shape(toItems(base, domainNames), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): env + subLabel=域名 (归类识别). */
    private static List<OptionItemVO> toItems(List<TopoCluster> clusters, Map<String, String> domainNames) {
        List<OptionItemVO> items = new ArrayList<>(clusters.size());
        for (TopoCluster c : clusters) {
            Map<String, Object> attrs = new LinkedHashMap<>(1, 1.0f);
            if (c.getEnv() != null) {
                attrs.put("env", c.getEnv().getCode());
            }
            String subLabel = c.getDomainId() == null ? null : domainNames.get(c.getDomainId());
            items.add(new OptionItemVO(c.getId(), c.getName(), subLabel, null, attrs));
        }
        return items;
    }
}
