package io.github.alablan.stoneplus.distribution.dto;

/**
 * 预检结果 VO — 同步秒级返回; 行级标注通过 rows 接口读取.
 *
 * @author Yanglf
 */
public record FileDistPreflightResultVO(
        int passCount,
        int failCount,
        int noteCount
) {
}
