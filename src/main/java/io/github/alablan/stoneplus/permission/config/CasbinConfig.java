package io.github.alablan.stoneplus.permission.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 权限系统配置装配 (SPEC_PERMISSION_SYSTEM §4).
 * <p>
 * Enforcer 由 {@link CasbinEnforcerHolder} 以 volatile 单例持有 (原子替换式 reload).
 *
 * @author Yanglf
 */
@Configuration
@EnableConfigurationProperties(PermissionProperties.class)
public class CasbinConfig {
}
