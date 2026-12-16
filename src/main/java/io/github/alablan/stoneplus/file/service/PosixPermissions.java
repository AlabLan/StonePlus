package io.github.alablan.stoneplus.file.service;

/**
 * POSIX 9 位权限工具 — MINA {@code Attributes.getPermissions()} 返回的是完整
 * st_mode int (含文件类型位, 如 0100644), 9 位权限需要自行剥离与组装
 * (SPEC_FILE_MANAGEMENT §1.3.3 注明的缺口).
 *
 * <pre>
 * bit 布局: [owner rwx][group rwx][other rwx] = 8 进制 0644 → rw-r--r--
 * </pre>
 *
 * @author Yanglf
 */
public final class PosixPermissions {

    /** 9 位权限掩码 — 与文件类型位 (S_IFREG / S_IFDIR...) 剥离 */
    public static final int PERM_MASK = 0777;

    private PosixPermissions() {
    }

    /** 从完整 st_mode 剥出 9 位权限 */
    public static int permBits(int mode) {
        return mode & PERM_MASK;
    }

    /** 组装: 9 位权限 + 原模式的类型位 (chmod 时不破坏文件类型信息) */
    public static int withTypeBits(int originalMode, int newPermBits) {
        return (originalMode & ~PERM_MASK) | (newPermBits & PERM_MASK);
    }

    /** 三段 8 进制字符串 ("644" / "0755") → 9 位权限; 非法返回 -1 */
    public static int parseOctal(String s) {
        if (s == null || s.isBlank()) {
            return -1;
        }
        String trimmed = s.trim();
        String digits = trimmed.startsWith("0") && trimmed.length() == 4 ? trimmed.substring(1) : trimmed;
        if (digits.length() != 3) {
            return -1;
        }
        int value = 0;
        for (char c : digits.toCharArray()) {
            if (c < '0' || c > '7') {
                return -1;
            }
            value = value * 8 + (c - '0');
        }
        return value;
    }

    /** 9 位权限 → 三位 8 进制字符串 (如 "644") */
    public static String toOctal(int permBits) {
        return Integer.toString(permBits & PERM_MASK, 8);
    }

    /** 9 位权限 + 类型字符 → 展示形态 "-rw-r--r--" */
    public static String toDisplay(char typeChar, int permBits) {
        StringBuilder sb = new StringBuilder(10);
        sb.append(typeChar);
        for (int section = 6; section >= 0; section -= 3) {
            int triple = (permBits >> section) & 7;
            sb.append((triple & 4) != 0 ? 'r' : '-');
            sb.append((triple & 2) != 0 ? 'w' : '-');
            sb.append((triple & 1) != 0 ? 'x' : '-');
        }
        return sb.toString();
    }

    /**
     * 按登录身份判定生效的 rwx 三元组 (uid=0 > user 位 > group 位 > other 位, 择一).
     * <p>
     * 近似判定: 不考虑 ACL / SELinux — 判定错误的最坏后果是按钮可点但操作失败,
     * 由错误文案兜底 (SPEC_FILE_MANAGEMENT §4.1 注).
     *
     * @param permBits   9 位权限
     * @param isOwner    登录名 == 条目属主
     * @param inGroup    登录用户主组 == 条目组
     * @param isRoot     登录账号 uid=0 — 内核读写操作无视 9 位权限位, 全按 7 判
     *                   (不判 x 位: root 执行仍需任一 x 位, 但本判定只消费 read/write)
     * @return 生效的 rwx 三元组 (0-7)
     */
    public static int effectiveTriple(int permBits, boolean isOwner, boolean inGroup, boolean isRoot) {
        if (isRoot) {
            return 7;
        }
        if (isOwner) {
            return (permBits >> 6) & 7;
        }
        if (inGroup) {
            return (permBits >> 3) & 7;
        }
        return permBits & 7;
    }

    public static boolean canRead(int triple) {
        return (triple & 4) != 0;
    }

    public static boolean canWrite(int triple) {
        return (triple & 2) != 0;
    }
}
