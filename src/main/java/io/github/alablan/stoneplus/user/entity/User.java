package io.github.alablan.stoneplus.user.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户主表 (SPEC §2.1).
 * <p>
 * 继承 {@link BaseEntity} — 走 CRUD, 含乐观锁 version + 6 审计字段.
 * 字段语义:
 * <ul>
 *     <li>{@code passwordHash} — BCrypt 60 字符, 由 {@code PasswordEncoder} 编码</li>
 *     <li>{@code status} — PENDING_APPROVAL / ACTIVE / LOCKED, 替代物理删除</li>
 *     <li>{@code lastLoginAt / lastLoginIp} — 最近一次登录成功时刻, 审计用</li>
 * </ul>
 * <p>
 * v3 起不再有 {@code role} 列 (V29 退役): 用户-角色多对多绑定唯一归属
 * casbin g 行 (sys_policy), 用户表不再保留"主角色"第二真相源
 * (SPEC_PERMISSION_SYSTEM §0.2 v3 决策).
 *
 * @author Yanglf
 */
@Getter
@Setter
@TableName("user")
public class User extends BaseEntity {

    private String username;
    private String passwordHash;
    private String email;
    private String phone;
    private UserStatus status;
    private Instant lastLoginAt;
    private String lastLoginIp;
}
