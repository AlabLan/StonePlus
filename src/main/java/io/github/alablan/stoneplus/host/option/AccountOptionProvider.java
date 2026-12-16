package io.github.alablan.stoneplus.host.option;

import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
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
 * 账号引用数据 provider (SPEC_OPTION_CHANNEL §3.4 type=account).
 * <p>
 * 取代老 {@code /accounts/dict} (hostId 过滤), 底层查询复用
 * {@code IHostAccountService.listSimple(hostId)} (轻量投影, 不查 password 等重列)。
 * <p>
 * 过滤器: {@code hostId} / {@code accountType} (精确) / {@code labelIds} (csv)
 * / {@code labelMatch=ANY|ALL} (缺省 ANY, 与分页接口口径一致)。
 * keyword 模糊匹配 username / ip (忽略大小写)。
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class AccountOptionProvider implements OptionProvider {

    private final IHostAccountService accountService;

    @Override
    public String type() {
        return "account";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("hostId", "accountType", "keyword", "labelIds", "labelMatch");
    }

    @Override
    public String keywordHint() {
        return "username / ip 模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<HostAccount> base = accountService.listSimple(q.filters().get("hostId"));

        // ids 优先 (已选回填): 命中即跳过 keyword/filters
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            List<HostAccount> hit = base.stream().filter(a -> idSet.contains(a.getId())).toList();
            return OptionQuery.shape(toItems(hit), q);
        }

        AccountType accountType = parseAccountType(q.filters().get("accountType"));
        Set<String> labelIdSet = parseCsv(q.filters().get("labelIds"));
        LabelMatchMode labelMatch = parseLabelMatch(q.filters().get("labelMatch"));
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();

        List<HostAccount> filtered = base.stream()
                .filter(a -> accountType == null || a.getAccountType() == accountType)
                .filter(a -> keyword == null || keyword.isEmpty()
                        || containsCi(a.getUsername(), keyword) || containsCi(a.getIp(), keyword))
                .toList();
        if (!labelIdSet.isEmpty()) {
            Map<String, List<String>> labelMap = accountService.mapLabelIds(
                    filtered.stream().map(HostAccount::getId).toList());
            filtered = filtered.stream()
                    .filter(a -> matchLabels(labelMap.getOrDefault(a.getId(), List.of()),
                            labelIdSet, labelMatch))
                    .toList();
        }
        return OptionQuery.shape(toItems(filtered), q);
    }

    /** 逐字段显式构造 (白名单 fail-closed): accountType / hostId / labelIds. */
    private List<OptionItemVO> toItems(List<HostAccount> accounts) {
        if (accounts.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> labelMap = accountService.mapLabelIds(
                accounts.stream().map(HostAccount::getId).toList());
        List<OptionItemVO> items = new ArrayList<>(accounts.size());
        for (HostAccount a : accounts) {
            Map<String, Object> attrs = new LinkedHashMap<>(3, 1.0f);
            attrs.put("accountType", a.getAccountType() == null ? null : a.getAccountType().name());
            attrs.put("hostId", a.getHostId());
            attrs.put("labelIds", labelMap.getOrDefault(a.getId(), List.of()));
            items.add(new OptionItemVO(a.getId(), a.getUsername(), a.getIp(), null, attrs));
        }
        return items;
    }

    private static boolean matchLabels(List<String> owned, Set<String> wanted, LabelMatchMode mode) {
        if (mode == LabelMatchMode.ALL) {
            return owned.containsAll(wanted);
        }
        return owned.stream().anyMatch(wanted::contains);
    }

    private static AccountType parseAccountType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AccountType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "accountType 取值非法: " + raw);
        }
    }

    private static LabelMatchMode parseLabelMatch(String raw) {
        if (raw == null || raw.isBlank()) {
            return LabelMatchMode.ANY;
        }
        try {
            return LabelMatchMode.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "labelMatch 仅支持 ANY|ALL: " + raw);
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
