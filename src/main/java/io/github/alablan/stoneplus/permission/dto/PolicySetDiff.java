package io.github.alablan.stoneplus.permission.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 策略行集差异 (Policy Inspector PV6 — key = "sub|obj", 三态).
 * <p>
 * 与 {@code PolicyServiceImpl} 的 keyOf/sameContent 同口径: 同 key 且内容异 = MODIFY.
 * 供 GET /policy-view (draft ↔ published) 与 GET /snapshots/{id} (snapshot ↔ published) 共用.
 *
 * @param added    target 有 base 无的 key
 * @param removed  base 有 target 无的 key
 * @param modified 双方都有的 key 但内容规整串不同
 * @author Yanglf
 */
public record PolicySetDiff(List<String> added, List<String> removed, List<String> modified) {

    public PolicySetDiff {
        added = List.copyOf(added);
        removed = List.copyOf(removed);
        modified = List.copyOf(modified);
    }

    /**
     * 预计算三态差异 (key 升序, 输出确定性).
     *
     * @param base      基准集 (如当前 PUBLISHED p)
     * @param target    对照集 (如草稿 p / 快照 p — added/removed 均以 target 视角)
     * @param keyFn     分组键 (sub|obj)
     * @param contentFn 内容规整串 (canonical; 同 key 不同串 = MODIFY)
     */
    public static <T> PolicySetDiff of(Iterable<T> base, Iterable<T> target,
                                       Function<T, String> keyFn, Function<T, String> contentFn) {
        Map<String, String> baseByKey = byKey(base, keyFn, contentFn);
        Map<String, String> targetByKey = byKey(target, keyFn, contentFn);
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> modified = new ArrayList<>();
        for (Map.Entry<String, String> e : targetByKey.entrySet()) {
            String baseContent = baseByKey.get(e.getKey());
            if (baseContent == null) {
                added.add(e.getKey());
            } else if (!baseContent.equals(e.getValue())) {
                modified.add(e.getKey());
            }
        }
        for (String key : baseByKey.keySet()) {
            if (!targetByKey.containsKey(key)) {
                removed.add(key);
            }
        }
        return new PolicySetDiff(added, removed, modified);
    }

    private static <T> Map<String, String> byKey(Iterable<T> rows, Function<T, String> keyFn,
                                                 Function<T, String> contentFn) {
        // TreeMap: 输出键升序; p 集规模小, 无需 LinkedHashMap 保序
        Map<String, String> map = new TreeMap<>();
        for (T row : rows) {
            map.put(keyFn.apply(row), contentFn.apply(row));
        }
        return map;
    }
}
