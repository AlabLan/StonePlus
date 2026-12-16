package io.github.alablan.stoneplus.release.support;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 发版路径与平台标记命名族 (SPEC_RELEASE_ROLLBACK §6.2) — 与 file-dist
 * ({@code .stoneplus-dist-*}) 和文件管理 ({@code .stoneplus-debug-start.log}) 同族但
 * <b>互不相交、不复用</b>: 归属可辨、防误删、幂等跳过可精确匹配前缀、残留清理只认自家的.
 * <p>
 * 命名族:
 * <ul>
 *     <li>传输临时: {@code {targetDir}/{fileName}.stoneplus-rel-tmp.{itemId}} —
 *     与最终落位同目录 (mv 原子落位依赖同文件系统), itemId 维度隔离并发传输</li>
 *     <li>备份根: {@code {deploy_path}/.stoneplus-rel-bak/{itemId}} — 单文件/交集备份的
 *     逐文件 cp -p 落点 (相对路径保持)</li>
 *     <li>整目录备份标记: {@code {targetDir 父目录}/.stoneplus-rel-bak.{itemId}.{ts}} —
 *     UNPACK_CLEAN 的 {@code mv} 零拷贝落点 (备份根在 deploy_path 内, 目录自身被 mv 时
 *     不能落自己肚子里, 必须用同层兄弟目录)</li>
 * </ul>
 * 路径工具与行执行器/预解析共用的单一真相源 — 对"父目录/末段名称"的理解必须逐字节一致.
 *
 * @author Yanglf
 */
public final class ReleasePaths {

    /** 传输临时文件后缀 ({@code .stoneplus-rel-tmp.<itemId>}) */
    public static final String TMP_MARKER = ".stoneplus-rel-tmp.";
    /** 备份根目录名 (deploy_path 下: {@code .stoneplus-rel-bak/<itemId>}) */
    public static final String BACKUP_ROOT_DIR = ".stoneplus-rel-bak";
    /** 整目录备份标记前缀 ({@code .stoneplus-rel-bak.<itemId>.<ts>}) */
    public static final String BACKUP_DIR_MARKER = ".stoneplus-rel-bak.";

    private ReleasePaths() {
    }

    /** 父目录: /a/b/c → /a/b, /a → / (入参为规范化无尾斜杠路径) */
    public static String parentOf(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int idx = p.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return p.substring(0, idx);
    }

    /** 末段名称: /a/b/c → c, /a → a */
    public static String nameOf(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int idx = p.lastIndexOf('/');
        return idx < 0 ? p : p.substring(idx + 1);
    }

    public static String joinPath(String parent, String name) {
        return parent.endsWith("/") ? parent + name : parent + "/" + name;
    }

    /** 传输临时路径: {targetDir}/{fileName}.stoneplus-rel-tmp.{itemId} (与落位同目录) */
    public static String tmpPath(String targetDir, String fileName, String itemId) {
        return joinPath(targetDir, fileName + TMP_MARKER + itemId);
    }

    /** 备份根: {deploy_path}/.stoneplus-rel-bak/{itemId} */
    public static String backupRoot(String deployPath, String itemId) {
        return joinPath(deployPath, BACKUP_ROOT_DIR + "/" + itemId);
    }

    /** 备份文件落点: {backupRoot}/{相对路径} (D8 原名记账 — 名字/子路径保持) */
    public static String backupFilePath(String backupRoot, String relativePath) {
        return joinPath(backupRoot, relativePath);
    }

    /** 整目录备份标记: {targetDir 父目录}/.stoneplus-rel-bak.{itemId}.{yyyyMMddHHmmssSSS} */
    public static String backupMarkerPath(String targetDir, String itemId, Instant now, ZoneId zone) {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").withZone(zone).format(now);
        return joinPath(parentOf(targetDir), BACKUP_DIR_MARKER + itemId + "." + stamp);
    }
}
