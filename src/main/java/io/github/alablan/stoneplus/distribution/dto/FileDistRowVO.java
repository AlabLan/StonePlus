package io.github.alablan.stoneplus.distribution.dto;

import io.github.alablan.stoneplus.distribution.enums.FileDistErrorCategory;
import io.github.alablan.stoneplus.distribution.enums.FileDistExistPolicy;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import io.github.alablan.stoneplus.distribution.enums.FileDistStage;

/**
 * 文件分发行 VO (列表 / 预检标注 / 执行进度轮询共用).
 * <p>
 * {@code stage} + {@code bytesTransferred} + {@code srcFileSize} 支撑前端
 * "传输中 45%" 的进度展示; 命令日志体积大, 只在行详情接口返回.
 *
 * @author Yanglf
 */
public record FileDistRowVO(
        String id,
        Integer rowNum,
        FileDistSrcLocation srcLocation,
        FileDistSrcType srcType,
        String srcIp,
        String srcUsername,
        String srcPath,
        String dstIp,
        String dstUsername,
        String dstPath,
        String dstName,
        Boolean mkdirFlag,
        FileDistExistPolicy existPolicy,
        String preCommand,
        String postCommand,
        FileDistItemStatus status,
        FileDistStage stage,
        FileDistStage failStage,
        FileDistErrorCategory errorCategory,
        String errorMessage,
        String srcMd5,
        String dstMd5,
        Long srcFileSize,
        Long bytesTransferred,
        Boolean dstExists,
        Boolean dstParentExists,
        String backupPath,
        Long durationMs
) {
}
