package io.github.alablan.stoneplus.permission.entity;

/**
 * 策略审计变更类型 (sys_policy_change_log.change_type, SPEC_PERMISSION_SYSTEM §3).
 *
 * @author Yanglf
 */
public enum PolicyChangeType {
    GRANT_UPDATE,
    ROLE_ASSIGN,
    PUBLISH,
    SNAPSHOT_RESTORE,
    ROLE_CREATE,
    ROLE_DISABLE,
    ROLE_DELETE,
    /** 角色父继承集全量替换 (v3 块4). */
    ROLE_PARENT_UPDATE,
    /** 策略仿真 (Phase 2, detail_json 记录请求与判定结果). */
    SIMULATE,
    /** 手动创建快照 (Policy Inspector PV10). */
    SNAPSHOT_CREATE,
    /** 快照备注编辑 (仅 name/description 可变, 内容禁改; Policy Inspector PV11). */
    SNAPSHOT_REMARK
}
