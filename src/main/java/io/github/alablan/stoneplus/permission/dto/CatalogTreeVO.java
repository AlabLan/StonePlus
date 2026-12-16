package io.github.alablan.stoneplus.permission.dto;

import java.util.List;

/**
 * 权限点分组树 (含每点当前生效的 PUBLISHED 授权概览).
 *
 * @author Yanglf
 */
public record CatalogTreeVO(
        String group,
        List<CatalogPointVO> points
) {
    public record CatalogPointVO(
            String code,
            String name,
            String kind,
            /** 当前 PUBLISHED 授权该点的角色码列表 (含通配授权的来源角色). */
            List<String> grantedRoleCodes
    ) {
        public CatalogPointVO {
            grantedRoleCodes = List.copyOf(grantedRoleCodes);
        }
    }
}
