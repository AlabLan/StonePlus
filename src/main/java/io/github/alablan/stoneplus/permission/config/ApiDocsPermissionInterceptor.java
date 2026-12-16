package io.github.alablan.stoneplus.permission.config;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.auth.exception.ForbiddenException;
import io.github.alablan.stoneplus.permission.annotation.PermissionChecker;
import io.github.alablan.stoneplus.permission.annotation.PermissionEnforcer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;

/**
 * API 文档入口收紧 (SPEC_PERMISSION_SYSTEM D14):
 * {@code /v3/api-docs} 与 {@code /swagger-ui/**} 从"任意已登录 (含 GUEST) 可看"
 * 收紧为需 {@code system:apidocs} 权限点 (种子挂 POWER_USER).
 * <p>
 * 刻意不放进 AuthFilter — auth 包保持叶子依赖纪律, 不得反向依赖 permission 包;
 * HandlerInterceptor 跑在 DispatcherServlet 内, AuthFilter (HIGHEST_PRECEDENCE+10)
 * 已先完成认证并填好 SecurityContext, 未登录请求到不了这里 (401 由 Filter 兜底).
 * <p>
 * 刻意收紧, 在 SPEC 变更说明中显式记录; 可用
 * {@code stone-plus.permission.apidocs-restricted=false} 回退到旧口径.
 *
 * @author Yanglf
 */
@Slf4j
@RequiredArgsConstructor
public class ApiDocsPermissionInterceptor implements HandlerInterceptor {

    private static final String PERM = "system:apidocs";

    private final PermissionChecker permissionChecker;
    private final PermissionProperties properties;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!properties.isApidocsRestricted()) {
            return true;
        }
        CurrentUser user = SecurityContext.get();
        if (user == null) {
            // filter 开启时不会到这里; 兜底 fail-closed
            throw new ForbiddenException("请先登录", null);
        }
        if (permissionChecker.isAllowed(user, PERM)) {
            return true;
        }
        List<String> roles = permissionChecker.currentRoleCodes(user.userId());
        log.info("[permission] apidocs 访问被拒: user={} roles={} uri={}",
                user.username(), roles, request.getRequestURI());
        throw new ForbiddenException(PermissionEnforcer.forbiddenMessage(roles), roles);
    }
}
