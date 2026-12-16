package io.github.alablan.stoneplus.file.dto;

import java.time.Instant;

/**
 * 目录条目 (SPEC_FILE_MANAGEMENT §6.2).
 * <p>
 * {@code readable} / {@code writable} 是服务端按 POSIX 权限的<b>近似预判定</b>
 * (不考虑 ACL / SELinux), 前端据此置灰按钮 — 避免点了才报错.
 *
 * @param name            文件名
 * @param path            canonical 后的绝对路径
 * @param directory       是否目录 (软链指向目录时仍为 false — 按链接本身判定)
 * @param symbolicLink    是否软链
 * @param size            字节数
 * @param permissions     展示形态 "-rw-r--r--"
 * @param permissionsRaw  9 位权限 int (chmod 对话框回显用)
 * @param owner           属主名
 * @param group           组名
 * @param modifyTime      修改时间 (UTC)
 * @param readable        预判定可读
 * @param writable        预判定可写
 * @author Yanglf
 */
public record FileEntry(
        String name,
        String path,
        boolean directory,
        boolean symbolicLink,
        long size,
        String permissions,
        int permissionsRaw,
        String owner,
        String group,
        Instant modifyTime,
        boolean readable,
        boolean writable
) {
}
