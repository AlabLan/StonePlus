package io.github.alablan.stoneplus.permission.annotation;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.catalog.PermissionPoint;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 权限判定统一入口 (SPEC_PERMISSION_SYSTEM §4) — AOP、WS 握手拦截器、
 * {@code /auth/me} 登录响应的 permissions[] 全部走这里, 杜绝第三处手工特判.
 * <p>
 * 权威通道: <b>casbin 唯一通道</b>. v3 起判定只需要 userId
 * (用户-角色-权限全部由 g/p 行表达, 主角色列已退役); 403 解释等需要
 * 角色集的场景用 {@link #currentRoleCodes(String)} 现查 g 行.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionChecker {

    private final CasbinEnforcerHolder enforcerHolder;
    private final IPolicyService policyService;

    /**
     * 权威通道判定.
     */
    public boolean isAllowed(CurrentUser user, String permCode) {
        if (user == null) {
            return false;
        }
        return isAllowed(user.userId(), permCode);
    }

    /** 直接给 userId 的判定 (/auth/me 登录响应等场景). */
    public boolean isAllowed(String userId, String permCode) {
        try {
            return enforcerHolder.enforce(userId, permCode);
        } catch (RuntimeException e) {
            log.warn("[permission] casbin enforce 异常, 按拒绝处理: userId={} perm={} err={}",
                    userId, permCode, e.getMessage());
            return false;
        }
    }

    /**
     * 该用户拥有的全部权限点 (catalog 全量 × enforce, ~36 次内存判定).
     * 供 /auth/me 与登录响应的 permissions[].
     */
    public List<String> listGranted(String userId) {
        List<String> granted = new ArrayList<>(PermissionCatalog.all().size());
        for (PermissionPoint point : PermissionCatalog.all()) {
            if (isAllowed(userId, point.code())) {
                granted.add(point.code());
            }
        }
        return List.copyOf(granted);
    }

    /**
     * 该用户当前绑定的角色码列表 (g 行现查, 排序稳定).
     * 供 403 解释 (ForbiddenException data.roles) / /auth/me / 登录响应.
     */
    public List<String> currentRoleCodes(String userId) {
        return policyService.listGRolesOf(SysPolicy.userSubject(userId)).stream()
                .map(SysPolicy::roleCodeOf)
                .filter(java.util.Objects::nonNull)
                .sorted()
                .toList();
    }
}
