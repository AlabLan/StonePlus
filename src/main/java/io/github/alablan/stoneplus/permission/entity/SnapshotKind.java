package io.github.alablan.stoneplus.permission.entity;

/**
 * 快照类型 (sys_policy_snapshot.kind, Policy Inspector PV12 / V30).
 *
 * @author Yanglf
 */
public enum SnapshotKind {
    /** 发布前自动备份 (被替换的旧生效集). */
    AUTO_PRE_PUBLISH,
    /** 发布点 (新生效集, 可能为 is_head). */
    PUBLISH_HEAD,
    /** 手动创建 (POST /admin/permission/snapshots). */
    MANUAL
}
