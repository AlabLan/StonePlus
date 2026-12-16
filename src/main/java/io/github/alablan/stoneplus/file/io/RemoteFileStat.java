package io.github.alablan.stoneplus.file.io;

import java.time.Instant;

/**
 * 远端文件属性 — 两条通道的<b>共同出参</b> (V13.5).
 * <p>
 * 普通通道从 SFTP 的 {@code SftpClient.Attributes} 映射, 高权限通道从
 * {@code find -printf} 的字段映射; 两者语义必须一致, 否则同一个文件在"开不开高权限"
 * 时会长得不一样. 关键对齐点:
 * <ul>
 *   <li>{@code symbolicLink} 按<b>链接本身</b>判定 (SFTP 用 lstat, find 用 {@code -P})</li>
 *   <li>{@code permBits} 只含 9 位权限位, 不含文件类型位 (与 {@code PosixPermissions.permBits} 同口径)</li>
 *   <li>{@code modifyTime} 为 UTC instant</li>
 * </ul>
 *
 * @param regularFile  是否普通文件 (在线编辑的前提)
 * @param directory    是否目录
 * @param symbolicLink 是否软链
 * @param size         字节数
 * @param owner        属主名 (查不到时是数字 uid — 对齐 {@code ls -n} 语义)
 * @param group        属组名
 * @param modifyTime   修改时间 (UTC); 解析不出时为 null
 * @param permBits     9 位权限 int
 * @author Yanglf
 */
public record RemoteFileStat(
        boolean regularFile,
        boolean directory,
        boolean symbolicLink,
        long size,
        String owner,
        String group,
        Instant modifyTime,
        int permBits
) {
}
