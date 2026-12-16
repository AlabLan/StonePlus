package io.github.alablan.stoneplus.permission.dto;

/**
 * 策略 g 行视图 (Policy Inspector §1.1 合同 — 恒 PUBLISHED, PV5).
 *
 * @author Yanglf
 */
public record GLineView(
        /** u:{userId} 或 r:{子角色码}. */
        String subject,
        /** r:{父角色码}. */
        String role,
        Kind kind,
        GDisplay _display
) {
    public enum Kind {
        /** u:{id} → r:{role} 用户绑定. */
        USER_BINDING,
        /** r:{子} → r:{父} 角色继承. */
        ROLE_INHERIT
    }

    /**
     * 富化子对象.
     *
     * @param userName    USER_BINDING 时 = username (用户已删 → null); ROLE_INHERIT 时恒 null
     * @param subjectName 角色继承时 = 子角色名; 用户绑定时 = username; 查不到 → null
     * @param roleName    父角色名; 角色已删 → null
     */
    public record GDisplay(String userName, String subjectName, String roleName) {
    }
}
