package io.github.alablan.stoneplus.permission.adapter;

import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.casbin.jcasbin.model.Model;
import org.casbin.jcasbin.persist.Adapter;

import java.util.List;

/**
 * 只读 Casbin Adapter (SPEC_PERMISSION_SYSTEM §2):
 * {@link #loadPolicy} 只加载 {@code publish_status='PUBLISHED'} 的 p/g 行;
 * 全部写方法 throw {@link UnsupportedOperationException} —
 * 策略变更一律走 Service (草稿/发布/审计/乐观锁), 不允许 Enforcer 直写库.
 *
 * @author Yanglf
 */
public class PublishedPolicyAdapter implements Adapter {

    private final SysPolicyMapper policyMapper;

    public PublishedPolicyAdapter(SysPolicyMapper policyMapper) {
        this.policyMapper = policyMapper;
    }

    @Override
    public void loadPolicy(Model model) {
        List<SysPolicy> rows = policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED));
        StaticListAdapter.loadRows(model, rows);
    }

    @Override
    public void savePolicy(Model model) {
        throw new UnsupportedOperationException(
                "只读 Adapter: 策略变更一律走 PolicyService (草稿/发布/审计), 禁止 Enforcer 直写库");
    }

    @Override
    public void addPolicy(String sec, String ptype, List<String> rule) {
        throw new UnsupportedOperationException("只读 Adapter: 禁止 Enforcer 直写库");
    }

    @Override
    public void removePolicy(String sec, String ptype, List<String> rule) {
        throw new UnsupportedOperationException("只读 Adapter: 禁止 Enforcer 直写库");
    }

    @Override
    public void removeFilteredPolicy(String sec, String ptype, int fieldIndex, String... fieldValues) {
        throw new UnsupportedOperationException("只读 Adapter: 禁止 Enforcer 直写库");
    }
}
