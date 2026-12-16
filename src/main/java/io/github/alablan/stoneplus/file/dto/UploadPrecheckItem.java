package io.github.alablan.stoneplus.file.dto;

import java.time.Instant;

/**
 * 单个文件的预检结论 (SPEC_FILE_MANAGEMENT §4.3.7).
 * <p>
 * {@code size} / {@code modifyTime} 是为了让用户在覆盖前能判断
 * "远端这个是不是我要覆盖的那个文件" —— 一次 lstat 本来就带这些信息, 零额外成本.
 *
 * @param name       sanitize 后的文件名 (与上传时的落点同名 — 预检与上传必须同口径 sanitize)
 * @param exists     远端是否已有同名项
 * @param directory  同名项是目录. 目录<b>不能覆盖</b> (SFTP 无法向已存在的目录写文件),
 *                   前端应对该行禁用「覆盖」并给出说明
 * @param size       同名文件字节数; 不存在时为 null (目录也可能返回非空值, 前端按 directory 优先判)
 * @param modifyTime 同名文件修改时间 (UTC); 不存在时为 null
 * @author Yanglf
 */
public record UploadPrecheckItem(
        String name,
        boolean exists,
        boolean directory,
        Long size,
        Instant modifyTime
) {

    /** 远端无同名 — 预检与上传兜底共用的"不存在"形态 */
    public static UploadPrecheckItem absent(String name) {
        return new UploadPrecheckItem(name, false, false, null, null);
    }
}
