package io.github.alablan.stoneplus.permission.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 权限系统配置 (SPEC_PERMISSION_SYSTEM §4).
 * <p>
 * 历史脉络: 双跑期的 {@code enforce-mode} (LEGACY/DUAL/CASBIN, D12) 在矩阵 IT
 * 证明两通道全等后于收口移除 — 现 casbin 为唯一权威判定通道, 不再有配置开关.
 *
 * @author Yanglf
 */
@Data
@ConfigurationProperties(prefix = "stone-plus.permission")
public class PermissionProperties {

    /**
     * /v3/api-docs 与 /swagger-ui 的访问收紧开关 (D14):
     * true 时需 system:apidocs 权限点 (种子挂 POWER_USER), false 时保持"任意已登录可看".
     */
    private boolean apidocsRestricted = true;
}
