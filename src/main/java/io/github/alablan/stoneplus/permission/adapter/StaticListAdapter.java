package io.github.alablan.stoneplus.permission.adapter;

import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import org.casbin.jcasbin.model.Model;
import org.casbin.jcasbin.persist.Adapter;

import java.util.List;

/**
 * 内存行集 Adapter (草稿仿真等一次性 Enforcer 用) — 与 {@link PublishedPolicyAdapter}
 * 同一加载语义, 数据源换成调用方给的行列表.
 *
 * @author Yanglf
 */
public class StaticListAdapter implements Adapter {

    private final List<SysPolicy> rows;

    public StaticListAdapter(List<SysPolicy> rows) {
        this.rows = List.copyOf(rows);
    }

    @Override
    public void loadPolicy(Model model) {
        loadRows(model, rows);
    }

    /**
     * 行 → model 加载 (两个 Adapter 共用).
     * <p>
     * <b>不走 CSV 文本解析</b> ({@code Helper.loadPolicyLine} 按逗号切词, 含逗号的
     * Aviator 规则如 {@code ipMatch(env.ip, '10.0.0.0/8')} 会被切成多列导致
     * "invalid policy size"), 直接以 token 列表 {@code addPolicy}.
     */
    static void loadRows(Model model, List<SysPolicy> rows) {
        for (SysPolicy row : rows) {
            if (SysPolicy.TYPE_P.equals(row.getPolicyType())) {
                model.addPolicy("p", "p", List.of(
                        row.getSubCode(), row.getObjCode(), row.getRuleExpr(), row.getEft()));
            } else if (SysPolicy.TYPE_G.equals(row.getPolicyType())) {
                model.addPolicy("g", "g", List.of(row.getgSubject(), row.getgRole()));
            }
        }
    }

    @Override
    public void savePolicy(Model model) {
        throw new UnsupportedOperationException("内存 Adapter: 不支持写");
    }

    @Override
    public void addPolicy(String sec, String ptype, List<String> rule) {
        throw new UnsupportedOperationException("内存 Adapter: 不支持写");
    }

    @Override
    public void removePolicy(String sec, String ptype, List<String> rule) {
        throw new UnsupportedOperationException("内存 Adapter: 不支持写");
    }

    @Override
    public void removeFilteredPolicy(String sec, String ptype, int fieldIndex, String... fieldValues) {
        throw new UnsupportedOperationException("内存 Adapter: 不支持写");
    }
}
