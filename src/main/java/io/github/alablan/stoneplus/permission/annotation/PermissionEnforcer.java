package io.github.alablan.stoneplus.permission.annotation;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.auth.exception.ForbiddenException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.List;

/**
 * {@link RequiresPermission} 切面实现 (SPEC_PERMISSION_SYSTEM §4).
 * <p>
 * 判定逻辑:
 * <ol>
 *     <li>未登录 ({@code SecurityContext.get() == null}) → 403 "请先登录"</li>
 *     <li>方法级注解覆盖类级 (反射解析, 方法级收紧类级)</li>
 *     <li>权威通道判定 ({@link PermissionChecker}, casbin 唯一通道)</li>
 *     <li>拒绝时 403 data 携带当前角色码列表 (v3: g 行现查, 多角色)</li>
 * </ol>
 * <p>
 * 开启联动 {@code stone-plus.auth.rbac-enabled} (与鉴权过滤体系同开同关):
 * test profile 默认关, RBAC IT 显式打开.
 *
 * @author Yanglf
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "stone-plus.auth.rbac-enabled", havingValue = "true", matchIfMissing = true)
public class PermissionEnforcer {

    private final PermissionChecker permissionChecker;

    @Pointcut("@annotation(annotation) || @within(annotation)")
    public void requiresPermissionPointcut(RequiresPermission annotation) {
    }

    @Around("requiresPermissionPointcut(annotation)")
    public Object enforce(ProceedingJoinPoint pjp, RequiresPermission annotation) throws Throwable {
        RequiresPermission effective = resolveAnnotation(pjp);
        if (effective != null) {
            annotation = effective;
        }
        if (annotation == null) {
            return pjp.proceed();
        }

        CurrentUser user = SecurityContext.get();
        if (user == null) {
            log.debug("[permission] 未登录访问标了 @RequiresPermission 的方法: {}", pjp.getSignature());
            throw new ForbiddenException("请先登录", null);
        }
        String permCode = annotation.value();
        if (permissionChecker.isAllowed(user, permCode)) {
            return pjp.proceed();
        }
        List<String> roles = permissionChecker.currentRoleCodes(user.userId());
        log.debug("[permission] 用户 {}(roles={}) 无权限点 {}: {}",
                user.username(), roles, permCode, pjp.getSignature());
        throw new ForbiddenException(forbiddenMessage(roles), roles);
    }

    private RequiresPermission resolveAnnotation(ProceedingJoinPoint pjp) {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Method method = sig.getMethod();
        RequiresPermission annotation = method.getAnnotation(RequiresPermission.class);
        if (annotation == null) {
            annotation = method.getDeclaringClass().getAnnotation(RequiresPermission.class);
        }
        return annotation;
    }

    /**
     * 403 文案 (v3): 不指责用户, 一律给出路 ——
     * 无角色绑定 (待审批/零授权) 提示去审批/分配; 有角色但缺权限点说明"角色未包含此功能",
     * 指向管理员开通 (角色是可运营的配置, 不是用户的过错).
     */
    public static String forbiddenMessage(List<String> roles) {
        return roles == null || roles.isEmpty()
                ? "您当前未绑定任何角色, 请联系管理员审批/分配角色后重试"
                : "当前角色暂未包含此功能, 如需使用请联系管理员开通";
    }
}
