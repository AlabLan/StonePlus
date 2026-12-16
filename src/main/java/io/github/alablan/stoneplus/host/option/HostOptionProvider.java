package io.github.alablan.stoneplus.host.option;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 主机引用数据 provider (SPEC_OPTION_CHANNEL §3.4 type=host).
 * <p>
 * 合并老 {@code /host/list} 与 {@code /host/list/collectable}:
 * <ul>
 *     <li>{@code scope=ENABLED} (默认) — UNVERIFIED + VERIFIED (复用 {@code IHostService.list()})</li>
 *     <li>{@code scope=COLLECTABLE} — 再含 FAILED, 排除 DISABLED (复用 {@code IHostService.listAllCollectable()})</li>
 * </ul>
 * 其余过滤器: {@code status} (精确, HostStatus name) / {@code labelIds} (csv, ANY 语义)。
 * keyword 模糊匹配 ip / hostname (忽略大小写)。
 * 标签回填批量走 {@code mapLabelIds}, 避免 N+1。
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class HostOptionProvider implements OptionProvider {

    private final IHostService hostService;

    @Override
    public String type() {
        return "host";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("scope", "status", "labelIds");
    }

    @Override
    public String keywordHint() {
        return "ip / hostname 模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        String scope = q.filters().getOrDefault("scope", "ENABLED");
        List<Host> base = switch (scope) {
            case "ENABLED" -> hostService.list();
            case "COLLECTABLE" -> hostService.listAllCollectable();
            default -> throw new BusinessException(ResultCode.BAD_REQUEST,
                    "scope 仅支持 ENABLED|COLLECTABLE, 当前=" + scope);
        };

        // ids 优先 (已选回填): 命中即跳过 keyword/filters
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            List<Host> hit = base.stream().filter(h -> idSet.contains(h.getId())).toList();
            return OptionQuery.shape(toItems(hit), q);
        }

        HostStatus status = parseStatus(q.filters().get("status"));
        Set<String> labelIdSet = parseCsv(q.filters().get("labelIds"));
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();

        List<Host> filtered = base.stream()
                .filter(h -> status == null || h.getStatus() == status)
                .filter(h -> keyword == null || keyword.isEmpty()
                        || containsCi(h.getIp(), keyword) || containsCi(h.getHostname(), keyword))
                .toList();
        if (!labelIdSet.isEmpty()) {
            Map<String, List<String>> labelMap = hostService.mapLabelIds(
                    filtered.stream().map(Host::getId).toList());
            filtered = filtered.stream()
                    .filter(h -> labelMap.getOrDefault(h.getId(), List.of()).stream()
                            .anyMatch(labelIdSet::contains))
                    .toList();
        }
        return OptionQuery.shape(toItems(filtered), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): osType / labelIds. */
    private List<OptionItemVO> toItems(List<Host> hosts) {
        if (hosts.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> labelMap = hostService.mapLabelIds(
                hosts.stream().map(Host::getId).toList());
        List<OptionItemVO> items = new ArrayList<>(hosts.size());
        for (Host h : hosts) {
            Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
            attrs.put("osType", h.getOsType());
            attrs.put("labelIds", labelMap.getOrDefault(h.getId(), List.of()));
            items.add(new OptionItemVO(
                    h.getId(),
                    h.getIp(),
                    h.getHostname(),
                    h.getStatus() == null ? null : h.getStatus().name(),
                    attrs));
        }
        return items;
    }

    private static HostStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return HostStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "status 取值非法: " + raw);
        }
    }

    private static Set<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> ids = new HashSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                ids.add(trimmed);
            }
        }
        return ids;
    }

    private static boolean containsCi(String value, String loweredKeyword) {
        return value != null && value.toLowerCase().contains(loweredKeyword);
    }
}
