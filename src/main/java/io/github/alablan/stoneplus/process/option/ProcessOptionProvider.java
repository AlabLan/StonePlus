package io.github.alablan.stoneplus.process.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 进程纳管引用数据 provider (SPEC_OPTION_CHANNEL §3.4 type=process).
 * <p>
 * 取代老 {@code /process/list} (复用 {@code IProcessManagedService.listByHostId};
 * 前端已无消费, 收通道后删除端点)。
 * <p>
 * 过滤器: {@code hostId} — 与老端点同语义, 缺省时返回空集 (全域进程清单不是通道场景,
 * 避免误把重表全量吐出)。
 * keyword 模糊匹配纳管名 (忽略大小写)。
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class ProcessOptionProvider implements OptionProvider {

    private final IProcessManagedService processService;

    @Override
    public String type() {
        return "process";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("hostId", "keyword");
    }

    @Override
    public String keywordHint() {
        return "纳管名模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        String hostId = q.filters().get("hostId");
        // hostId 缺省 = 老 /process/list 语义外的查询, 直接空集 (fail-closed)
        boolean hostScoped = hostId != null && !hostId.isBlank();
        List<ProcessManaged> base = hostScoped
                ? processService.listByHostId(hostId)
                : List.of();

        // ids 优先 (已选回填): 命中即跳过 keyword
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(p -> idSet.contains(p.getId())).toList();
            return OptionQuery.shape(toItems(base), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(p -> p.getName() != null
                            && p.getName().toLowerCase().contains(keyword))
                    .toList();
        }
        return OptionQuery.shape(toItems(base), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): accountId / entryMode. */
    private static List<OptionItemVO> toItems(List<ProcessManaged> processes) {
        List<OptionItemVO> items = new ArrayList<>(processes.size());
        for (ProcessManaged p : processes) {
            Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
            attrs.put("accountId", p.getAccountId());
            attrs.put("entryMode", p.getEntryMode() == null ? null : p.getEntryMode().name());
            items.add(new OptionItemVO(
                    p.getId(),
                    p.getName(),
                    p.getHostId(),
                    p.getBusinessState() == null ? null : p.getBusinessState().name(),
                    attrs));
        }
        return items;
    }
}
