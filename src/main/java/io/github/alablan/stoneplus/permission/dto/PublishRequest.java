package io.github.alablan.stoneplus.permission.dto;

import jakarta.validation.constraints.Size;

/**
 * 发布请求体 (POST /admin/permission/publish, Policy Inspector PV8).
 * <p>
 * 可空 (兼容无 body 调用); remark 无条件落 PUBLISH 审计 detail
 * (checksum 去重吞新快照行时备注仍在审计留痕), 非空时同时覆盖新 head 快照 description.
 *
 * @author Yanglf
 */
public record PublishRequest(
        @Size(max = 255, message = "备注最长 255 字符")
        String remark
) {
}
