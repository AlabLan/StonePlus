package io.github.alablan.stoneplus.distribution.enums;

/**
 * 源位置 (SPEC_FILE_DISTRIBUTION §1.2): 远端纳管主机 / 平台部署本机.
 * <p>
 * LOCAL = 源已在部署服务器磁盘上, 本地流读零 SSH、不吃源主机限流 (与 REMOTE 正交于
 * 源类型 FILE/DIR: LOCAL+DIR 走本地 tar 流式直出, 零平台临时文件).
 *
 * @author Yanglf
 */
public enum FileDistSrcLocation {
    REMOTE,
    LOCAL
}
