package io.github.alablan.stoneplus.permission.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 角色元数据 (sys_role, SPEC_PERMISSION_SYSTEM §3).
 * <p>
 * {@code code} 是 casbin 主体 {@code r:{code}} 的后半段; 内置 4 角色 (builtin=1)
 * 不可删 / 不可改 code.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_role")
public class SysRole extends BaseEntity {

    /** 角色码 (r: 前缀之后的部分), 大写/下划线, 如 OPS_READONLY. */
    @TableField("code")
    private String code;

    @TableField("name")
    private String name;

    @TableField("description")
    private String description;

    /** 1=内置 (GUEST/USER/POWER_USER/ADMIN). */
    @TableField("builtin")
    private Integer builtin;

    /** 0=禁用 (禁用不删 g, 授权判定即失效); 1=启用. */
    @TableField("status")
    private Integer status;
}
