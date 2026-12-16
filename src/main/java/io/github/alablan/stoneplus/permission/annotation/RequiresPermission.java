package io.github.alablan.stoneplus.permission.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 权限点鉴权注解 (SPEC_PERMISSION_SYSTEM §4) — 历史上由角色三档注解鉴权,
 * 换芯后改为权限点编码唯一权威.
 * <p>
 * value 为单个权限点编码 (如 {@code account:password:view}), 必须存在于
 * {@link io.github.alablan.stoneplus.permission.catalog.PermissionCatalog}
 * (启动期 CatalogValidator 强校验, 非法引用直接启动失败).
 * <p>
 * 方法级覆盖类级 (收口/放宽均以方法级为准), 判定由 {@link PermissionEnforcer}
 * 走 casbin 唯一通道.
 *
 * @author Yanglf
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

    /** 权限点编码, 单个. */
    String value();
}
