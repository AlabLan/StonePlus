package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;

/**
 * 策略审计写入 (REQUIRES_NEW, 同 UserLoginLog 先例 — 外层回滚不吞审计).
 *
 * @author Yanglf
 */
public interface IPolicyChangeLogService {

    /** 记录一次变更; detail 会被 JSON 序列化进 detail_json. */
    void log(PolicyChangeType changeType, Object detail);

    /** 带快照关联的变更记录 (发布/恢复用). */
    void log(PolicyChangeType changeType, String snapshotId, Object detail);
}
