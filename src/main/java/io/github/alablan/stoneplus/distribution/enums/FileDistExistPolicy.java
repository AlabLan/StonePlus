package io.github.alablan.stoneplus.distribution.enums;

/**
 * 目标已存在时的策略 (SPEC_FILE_DISTRIBUTION §0.5).
 * <p>
 * 目录模式禁止 {@link #OVERWRITE} — 裸覆盖目录意味着平台在目标机执行 rm -rf;
 * 目录的"备份后覆盖" = mv 改名零拷贝挪走旧目录, 全程零删除.
 *
 * @author Yanglf
 */
public enum FileDistExistPolicy {
    SKIP,
    OVERWRITE,
    BACKUP_OVERWRITE
}
