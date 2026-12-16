package io.github.alablan.stoneplus.distribution.dto;

/**
 * Excel 上传解析结果 VO — 同步解析秒回, 前端跳转草稿详情页.
 *
 * @author Yanglf
 */
public record FileDistImportResultVO(
        String taskId,
        int rowCount,
        int validCount,
        int invalidCount
) {
}
