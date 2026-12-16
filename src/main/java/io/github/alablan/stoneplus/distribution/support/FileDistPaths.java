package io.github.alablan.stoneplus.distribution.support;

/**
 * 文件分发路径与平台标记命名族 (SPEC_FILE_DISTRIBUTION §0.5).
 * <p>
 * 命名族与文件管理 {@code .stoneplus-debug-start.log} 同族: 归属可辨、防误删、
 * "备份不参与目标已存在判定"可精确匹配前缀、备份清理只认自家的.
 * <p>
 * 路径工具是预检与行执行器<b>共用</b>的单一真相源 — 两侧对"父目录/末段名称"的
 * 理解必须逐字节一致, 否则预检说可写、执行却落错位置.
 *
 * @author Yanglf
 */
public final class FileDistPaths {

    /** 传输临时文件后缀 (传到最终路径旁, 校验通过后 mv/解包落位) */
    public static final String TMP_SUFFIX = ".stoneplus-dist-tmp";
    /** 远端目录打包文件名前缀 ({@code .stoneplus-dist-pack.<任务标记>.tar}) */
    public static final String PACK_PREFIX = ".stoneplus-dist-pack.";
    /** 备份文件标记 ({@code <名称>.stoneplus-dist-bak.<yyyyMMddHHmmssSSS>}) */
    public static final String BACKUP_MARKER = ".stoneplus-dist-bak.";

    private FileDistPaths() {
    }

    /** 父目录: /a/b/c → /a/b, /a → / (入参为规范化无尾斜杠路径) */
    public static String parentOf(String path) {
        int idx = path.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return path.substring(0, idx);
    }

    /** 末段名称: /a/b/c → c, /a → a */
    public static String nameOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }

    public static String joinPath(String parent, String name) {
        return parent.endsWith("/") ? parent + name : parent + "/" + name;
    }

    /** 文件模式传输临时路径: <最终路径>.stoneplus-dist-tmp */
    public static String tmpPath(String dstPath) {
        return dstPath + TMP_SUFFIX;
    }

    /** 目录模式目标侧临时 tar: <父目录>/.stoneplus-dist-pack.<taskId>.<rowNum>.tar */
    public static String tmpPackPath(String dstParent, String taskId, int rowNum) {
        return joinPath(dstParent, PACK_PREFIX + taskId + "." + rowNum + ".tar");
    }

    /**
     * 源侧打包产物: <源父目录>/.stoneplus-dist-pack.<taskId>.<目录名>.tar.
     * <p>
     * 名称必须含源目录名 (2026-10-16 修复): 打包去重 key = (主机, 账号, 源目录),
     * 同任务同父目录下不同子目录的多行会各自打包 — 若产物路径只含 taskId,
     * 两个 tar 并发写同一文件会交错损坏, 读到坏包 (校验失败) 甚至解包坏档。
     * 唯一性: 同 (父目录, 目录名) = 同源路径 = 同一打包; 不同源 → 路径必不同。
     */
    public static String packPath(String srcParent, String taskId, String dirName) {
        return joinPath(srcParent, PACK_PREFIX + taskId + "." + dirName + ".tar");
    }

    /**
     * 目录模式解包暂存目录: <目标父目录>/.stoneplus-dist-unpack.<taskId>.<rowNum>.
     * <p>
     * 解包先进暂存、整体 mv 落位 (2026-10-16 修复): 直接解包到目标父目录时,
     * 解出目录 {父目录}/{源目录名} 会与源目录同路径 (同主机同父目录自复制场景),
     * tar 解包覆盖源目录后 mv 改名 = "移动"而非"复制"。暂存隔离后源目录永不触碰;
     * 暂存在目标父目录下 → mv 同文件系统原子落位。
     */
    public static String unpackStagingPath(String dstParent, String taskId, int rowNum) {
        return joinPath(dstParent, ".stoneplus-dist-unpack." + taskId + "." + rowNum);
    }

    /**
     * 备份名: <原名称>.stoneplus-dist-bak.<yyyyMMddHHmmssSSS> (毫秒位防同秒碰撞).
     * <p>
     * 时区由调用方传入 (默认北京时间, {@code stone-plus.file-dist.backup-timestamp-zone} 可配) —
     * 2026-10-22 前曾固定 UTC, 备份名比北京时间慢 8h 被用户报告.
     */
    public static String backupPath(String originalPath, java.time.Instant now, java.time.ZoneId zone) {
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
                .withZone(zone).format(now);
        return originalPath + BACKUP_MARKER + stamp;
    }
}
