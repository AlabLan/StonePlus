package io.github.alablan.stoneplus.permission.config;

import io.github.alablan.stoneplus.permission.annotation.PermissionChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 权限系统 Web 装配: 注册 API 文档收紧拦截器 (D14).
 * <p>
 * 与 AuthFilter 同开关: filter 关闭 (test profile) 时不注册,
 * 避免在无 SecurityContext 的测试上下文里 fail-closed 误伤.
 *
 * @author Yanglf
 */
@Configuration
@RequiredArgsConstructor
@ConditionalOnProperty(name = "stone-plus.auth.filter-enabled", havingValue = "true", matchIfMissing = true)
public class PermissionWebConfig implements WebMvcConfigurer {

    private final PermissionChecker permissionChecker;
    private final PermissionProperties properties;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new ApiDocsPermissionInterceptor(permissionChecker, properties))
                .addPathPatterns("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**");
    }
}
