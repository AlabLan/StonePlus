package io.github.alablan.stoneplus.permission.ctx;

/**
 * 属性维度 (SPEC_PERMISSION_SYSTEM §Phase 3 三维上下文).
 *
 * @author Yanglf
 */
public enum AttributeDimension {
    /** 用户静态属性 (user.id/username/role/status/...). */
    USER,
    /** 环境原始属性 (env.ip/device/browser/os/timestamp). */
    ENV_RAW,
    /** 环境派生属性 (env.hourOfDay/dayOfWeek/isWorkTime). */
    ENV_COMPUTED
}
