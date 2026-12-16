package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 权限反查单点结果.
 *
 * @param permCode        权限点编码
 * @param name            中文展示名
 * @param group           目录分组
 * @param allowed         最终判定 (含 eft 合成与 deny 否决)
 * @param explains        enforceEx 解释串
 * @param matchedPolicies 命中策略清单 (来源角色 + rule + 裁决)
 * @author Yanglf
 */
public record EffectivePointVO(
        String permCode,
        String name,
        String group,
        boolean allowed,
        List<String> explains,
        List<EffectiveMatchedPolicy> matchedPolicies
) {
    public EffectivePointVO {
        explains = explains == null ? List.of() : List.copyOf(explains);
        matchedPolicies = matchedPolicies == null ? List.of() : List.copyOf(matchedPolicies);
    }
}
