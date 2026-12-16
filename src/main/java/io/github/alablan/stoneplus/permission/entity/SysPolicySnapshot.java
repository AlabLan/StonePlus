package io.github.alablan.stoneplus.permission.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 策略快照 (sys_policy_snapshot, SPEC_PERMISSION_SYSTEM §3 D9).
 * <p>
 * 发布前自动快照 (checksum 去重); 恢复快照 = 恢复到<b>草稿区</b>, 须人工再发布 (防"悄悄回滚生效").
 * {@code is_head} = 当前生效集指针, 全表至多一行.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_policy_snapshot")
public class SysPolicySnapshot extends CreateOnlyBaseEntity {

    @TableField("name")
    private String name;

    @TableField("description")
    private String description;

    @TableField("policy_count")
    private Integer policyCount;

    /** 整集 PUBLISHED p 的 JSON 数组 (DTO 化: subCode/objCode/ruleExpr/eft). */
    @TableField("snapshot_data")
    private String snapshotData;

    /** SHA256 (规整后的 snapshot_data), 去重用. */
    @TableField("checksum")
    private String checksum;

    /** 1=当前生效集快照指针. */
    @TableField("is_head")
    private Integer isHead;

    /** 快照类型 (V30, {@link SnapshotKind} name; AUTO_PRE_PUBLISH/PUBLISH_HEAD/MANUAL). */
    @TableField("kind")
    private String kind;

    /** 操作者 (V30; 发布/手动快照的操作者用户名, 老数据推不出留 NULL). */
    @TableField("operator")
    private String operator;
}
