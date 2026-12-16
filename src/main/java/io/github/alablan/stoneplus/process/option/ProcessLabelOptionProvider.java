package io.github.alablan.stoneplus.process.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务标签引用数据 provider (SPEC_OPTION_CHANNEL §3.4 type=process-label).
 * <p>
 * 取代老 {@code /process-label/list}; 复用 {@code IProcessLabelService.list()}
 * (service 方法保留 — 域内其他调用方在用)。
 * keyword 模糊匹配标签名 (忽略大小写); attrs 白名单仅 {@code color}。
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class ProcessLabelOptionProvider implements OptionProvider {

    private final IProcessLabelService labelService;

    @Override
    public String type() {
        return "process-label";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("keyword");
    }

    @Override
    public String keywordHint() {
        return "标签名模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<ProcessLabel> base = labelService.list();

        // ids 优先 (已选回填): 命中即跳过 keyword
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(l -> idSet.contains(l.getId())).toList();
            return OptionQuery.shape(toItems(base), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(l -> l.getLabelName() != null
                            && l.getLabelName().toLowerCase().contains(keyword))
                    .toList();
        }
        return OptionQuery.shape(toItems(base), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): color. */
    private static List<OptionItemVO> toItems(List<ProcessLabel> labels) {
        List<OptionItemVO> items = new ArrayList<>(labels.size());
        for (ProcessLabel l : labels) {
            Map<String, Object> attrs = new LinkedHashMap<>(1, 1.0f);
            attrs.put("color", l.getColor());
            items.add(new OptionItemVO(l.getId(), l.getLabelName(), null, null, attrs));
        }
        return items;
    }
}
