package io.github.alablan.stoneplus.option.dto;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * 引用数据条目 VO (SPEC_OPTION_CHANNEL §3.3) — 全类型统一形状, 属性白名单 fail-closed.
 *
 * @param id       业务主键
 * @param label    主展示名
 * @param subLabel 次展示 (可 null)
 * @param status   状态枚举 name (可 null)
 * @param attrs    类型专属白名单字段 (SPEC §3.4); <b>null 值条目被剔除</b> —
 *                 Map.copyOf 拒绝 null 值 (2026-11-08 线上炸过: env 未填的集群 →
 *                 /options/topo-cluster NPE), 而可空字段 (env/osType/color...) 在
 *                 "未填" 与 "不存在" 两种语义下前端消费方式等价 (attrs.env ?? undefined)
 * @author Yanglf
 */
public record OptionItemVO(
        String id,
        String label,
        String subLabel,
        String status,
        Map<String, Object> attrs) {

    public OptionItemVO {
        if (attrs == null) {
            attrs = Map.of();
        } else {
            attrs = attrs.entrySet().stream()
                    .filter(e -> e.getValue() != null)
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        }
    }
}
