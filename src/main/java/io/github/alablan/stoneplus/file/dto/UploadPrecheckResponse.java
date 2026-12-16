package io.github.alablan.stoneplus.file.dto;

import java.util.List;

/**
 * POST /files/upload-precheck 响应 (SPEC_FILE_MANAGEMENT §4.3.7).
 *
 * @param targetDir canonical 后的目标目录 — 与请求值可能不同 (软链 / {@code ..} 解析后),
 *                  前端可据此提示真实落点
 * @param items     与请求 {@code names} <b>同序同长</b>的结论列表 (逐个对应, 前端按下标或名字对齐都可)
 * @author Yanglf
 */
public record UploadPrecheckResponse(
        String targetDir,
        List<UploadPrecheckItem> items
) {
}
