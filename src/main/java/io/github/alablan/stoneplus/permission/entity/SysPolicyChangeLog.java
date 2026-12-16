package io.github.alablan.stoneplus.permission.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 策略审计 (sys_policy_change_log, SPEC_PERMISSION_SYSTEM §3).
 * <p>
 * 插入-only, 写入走 {@code REQUIRES_NEW} (同 UserLoginLog 先例, 防外层回滚吞审计).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_policy_change_log")
public class SysPolicyChangeLog extends CreateOnlyBaseEntity {

    /** GRANT_UPDATE / ROLE_ASSIGN / PUBLISH / SNAPSHOT_RESTORE / ROLE_CREATE / ROLE_DISABLE / ROLE_DELETE. */
    @TableField("change_type")
    private String changeType;

    @TableField("operator")
    private String operator;

    /** 变更明细 JSON. */
    @TableField("detail_json")
    private String detailJson;

    /** 关联快照 (发布/恢复时), 可空. */
    @TableField("snapshot_id")
    private String snapshotId;
}
