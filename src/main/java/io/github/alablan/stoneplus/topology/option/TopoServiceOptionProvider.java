package io.github.alablan.stoneplus.topology.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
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
 * 引用数据通道 - 逻辑服务下拉 (type=topo-service): 绑定弹窗选服务 / 发版选服务主体用.
 * <p>
 * attrs 白名单 fail-closed: 仅 category; subLabel 带 description (辅助同名甄别).
 * domainId filter 特殊值 {@code NONE} = 只出未归属服务集 (domain_id IS NULL)
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class TopoServiceOptionProvider implements OptionProvider {

    private final TopoServiceMapper serviceMapper;
    private final TopoDomainMapper domainMapper;

    @Override
    public String type() {
        return "topo-service";
    }

    @Override
    public Set<String> supportedFilters() {
        // domainId: 业务域切片 (V35 SPEC_SERVICE_DOMAIN; 发版向导按域收敛服务集候选)
        return Set.of("keyword", "domainId");
    }

    @Override
    public String keywordHint() {
        return "服务名模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<TopoService> base = serviceMapper.selectList(
                new LambdaQueryWrapper<TopoService>()
                        .orderByAsc(TopoService::getCategory)
                        .orderByAsc(TopoService::getName));
        Map<String, String> domainNames = domainMapper.selectList(null).stream()
                .collect(Collectors.toMap(TopoDomain::getId, TopoDomain::getName, (a, b) -> a));
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(s -> idSet.contains(s.getId())).toList();
            return OptionQuery.shape(toItems(base, domainNames), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(s -> s.getName() != null && s.getName().toLowerCase().contains(keyword))
                    .toList();
        }
        // domainId 过滤: 命中归属该域的服务集; 特殊值 NONE = 未归属 (domain_id IS NULL,
        // 供「建包选未归属域 → 下拉出未归属服务集」场景, 与 topo UI「未归属」虚拟桶同语义)
        String domainId = q.filters().get("domainId");
        if (domainId != null && !domainId.isBlank()) {
            base = "NONE".equals(domainId.trim())
                    ? base.stream().filter(s -> s.getDomainId() == null).toList()
                    : base.stream().filter(s -> domainId.equals(s.getDomainId())).toList();
        }
        return OptionQuery.shape(toItems(base, domainNames), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): category + domain 归属 + subLabel=域名 · description (同名甄别/归类识别). */
    private static List<OptionItemVO> toItems(List<TopoService> services, Map<String, String> domainNames) {
        List<OptionItemVO> items = new ArrayList<>(services.size());
        for (TopoService s : services) {
            Map<String, Object> attrs = new LinkedHashMap<>(3, 1.0f);
            if (s.getCategory() != null) {
                attrs.put("category", s.getCategory().getCode());
            }
            if (s.getDomainId() != null) {
                attrs.put("domainId", s.getDomainId());
                String domainName = domainNames.get(s.getDomainId());
                if (domainName != null) {
                    attrs.put("domainName", domainName);
                }
            }
            String domainName = s.getDomainId() == null ? null : domainNames.get(s.getDomainId());
            String subLabel = domainName == null ? s.getDescription()
                    : (s.getDescription() == null ? domainName : domainName + " · " + s.getDescription());
            items.add(new OptionItemVO(s.getId(), s.getName(), subLabel, null, attrs));
        }
        return items;
    }
}
