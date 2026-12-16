package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 账号权限类型.
 * <p>
 * 设计要点:
 * <ul>
 *     <li>编码"是否能 sudo"和"sudo 是否需要密码"两个维度</li>
 *     <li>{@link #privilege} 用于 SSH Operation 排序选择 operator</li>
 *     <li>{@link #canOperateOn} 判定当前账号能否对 target 执行特权操作 (如 passwd)</li>
 * </ul>
 *
 * <h2>使用示例</h2>
 * <pre>{@code
 * // changePassword Operation: 挑选能重置 target 密码的 operator
 * HostAccount operator = accounts.stream()
 *     .filter(a -> a.getAccountType().canOperateOn(targetUsername, a.getUsername()))
 *     .max(Comparator.comparingInt(a -> a.getAccountType().getPrivilege()))
 *     .orElseThrow(...);
 * }</pre>
 *
 * @author Yanglf
 */
public enum AccountType {

    /** root: 隐式拥有所有权限 */
    ROOT(100, true, false),
    /** sudo NOPASSWD: ALL, 无需输入密码即可 sudo */
    SUDO_NOPASS(80, true, true),
    /** sudo (需输入自身密码) */
    SUDO_PASS(60, true, true),
    /** 普通账号, 无 sudo 能力 */
    NORMAL(0, false, false);

    @EnumValue
    @JsonValue
    private final String code;

    /** 权限级别, 数值越大权限越高; Operation 选 operator 时按此降序 */
    private final int privilege;
    /** 是否能执行特权命令 (sudo / su) */
    private final boolean canSudo;
    /** sudo 时是否需要交互输入密码 (仅 canSudo=true 时有意义) */
    private final boolean sudoRequiresPassword;

    AccountType(int privilege, boolean canSudo, boolean sudoRequiresPassword) {
        this.code = name();
        this.privilege = privilege;
        this.canSudo = canSudo;
        this.sudoRequiresPassword = sudoRequiresPassword;
    }

    public String getCode() {
        return code;
    }

    public int getPrivilege() {
        return privilege;
    }

    public boolean isCanSudo() {
        return canSudo;
    }

    public boolean isSudoRequiresPassword() {
        return sudoRequiresPassword;
    }

    /**
     * 判定当前账号能否对 targetUsername 执行特权操作.
     * <p>
     * 规则:
     * <ul>
     *     <li>非可 sudo 账号 → 不能</li>
     *     <li>ROOT → 可以改任何账号</li>
     *     <li>其他可 sudo 账号 → 不能改自己 (避免自锁死)</li>
     * </ul>
     */
    public boolean canOperateOn(String targetUsername, String selfUsername) {
        if (!canSudo) return false;
        if (this == ROOT) return true;
        return !selfUsername.equals(targetUsername);
    }
}