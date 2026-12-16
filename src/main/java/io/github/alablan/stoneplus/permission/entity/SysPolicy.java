package io.github.alablan.stoneplus.permission.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 策略行 (sys_policy, SPEC_PERMISSION_SYSTEM §3) — p/g 同表, 无 FK.
 * <p>
 * p 行: sub_code=r:{role}, obj_code=权限点编码 (可 xxx:* 尾通配), rule_expr 恒 no_rule (Phase 3 前).
 * g 行: g_subject=u:{userId} 或 r:{子角色}, g_role=r:{父角色}; <b>g 行恒 PUBLISHED</b> (D10 直改直生效).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_policy")
public class SysPolicy extends BaseEntity {

    public static final String TYPE_P = "p";
    public static final String TYPE_G = "g";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String NO_RULE = "no_rule";
    public static final String EFT_ALLOW = "allow";
    public static final String EFT_DENY = "deny";

    @TableField("policy_type")
    private String policyType;

    /** p: r:{roleCode}. */
    @TableField("sub_code")
    private String subCode;

    /** p: 权限点编码 (可为 xxx:* 通配). */
    @TableField("obj_code")
    private String objCode;

    @TableField("rule_expr")
    private String ruleExpr;

    @TableField("eft")
    private String eft;

    /** 前端条件语法树 (Phase 3 启用). */
    @TableField("condition_json")
    private String conditionJson;

    /** g: u:{userId} 或 r:{子角色码}. */
    @TableField("g_subject")
    private String gSubject;

    /** g: r:{父角色码}. */
    @TableField("g_role")
    private String gRole;

    @TableField("publish_status")
    private String publishStatus;

    @TableField("remark")
    private String remark;

    // ============ 显式访问器 ============
    // 小驼峰单字母前缀字段 (gSubject/gRole): Lombok 会生成 getGSubject/getGRole,
    // 但 MyBatis-Plus lambda 列解析 (getXxx → decapitalize) 需要 "getgSubject" 形态
    // 才能映射回 gSubject 属性; 显式声明后 Lombok 跳过自动生成, 双端一致.

    public String getgSubject() {
        return gSubject;
    }

    public void setgSubject(String gSubject) {
        this.gSubject = gSubject;
    }

    public String getgRole() {
        return gRole;
    }

    public void setgRole(String gRole) {
        this.gRole = gRole;
    }

    /** casbin 主体编码: r:{roleCode}. */
    public static String roleSubject(String roleCode) {
        return "r:" + roleCode;
    }

    /** casbin 用户主体编码: u:{userId}. */
    public static String userSubject(String userId) {
        return "u:" + userId;
    }

    /** 从 r:{roleCode} 还原角色码. */
    public static String roleCodeOf(String subject) {
        return subject != null && subject.startsWith("r:") ? subject.substring(2) : null;
    }

    /** 从 u:{userId} 还原用户 ID. */
    public static String userIdOf(String subject) {
        return subject != null && subject.startsWith("u:") ? subject.substring(2) : null;
    }
}
