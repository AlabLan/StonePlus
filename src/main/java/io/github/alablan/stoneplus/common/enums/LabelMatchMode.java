package io.github.alablan.stoneplus.common.enums;

/**
 * 标签筛选匹配模式 (列表分页 labelIds 多选条件的语义开关).
 * <ul>
 *     <li>{@link #ALL} — 同时含全部所选标签 (交集); 任一标签无命中即空结果, 可短路.</li>
 *     <li>{@link #ANY} — 含任一所选标签 (并集); 与 host/account 列表页历史上固定 OR 的语义一致.</li>
 * </ul>
 * <p>
 * 来源: 服务列表页 (process/systemd) 先引入 全部/任一 开关, 随后 host/account 两页对齐;
 * 放 common 供四个业务域共用. Controller 层 {@code @RequestParam(defaultValue = "ALL")},
 * 非法值由 Spring 枚举转换拒绝 (400).
 */
public enum LabelMatchMode {
    ALL,
    ANY
}
