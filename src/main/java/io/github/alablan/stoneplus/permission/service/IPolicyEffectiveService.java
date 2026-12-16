package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.EffectiveResponse;

/**
 * 权限反查 (SPEC_PERMISSION_SYSTEM §5, Phase 3 — "为什么这个用户能/不能做这个操作").
 *
 * @author Yanglf
 */
public interface IPolicyEffectiveService {

    /**
     * catalog 全量 × enforce 矩阵 + 命中策略来源角色 + g 链路径.
     *
     * @param userId 目标用户
     * @param scope  PUBLISHED (生效集) / DRAFT (草稿集 + 已发布 g)
     */
    EffectiveResponse effective(String userId, String scope);
}
