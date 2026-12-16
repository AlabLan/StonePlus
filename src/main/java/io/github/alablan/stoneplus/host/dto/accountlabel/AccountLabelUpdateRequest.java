package io.github.alablan.stoneplus.host.dto.accountlabel;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 更新账号标签 Request.
 * <p>
 * 字段白名单: labelName / labelDesc / color; 与 Create 结构一致 (name 必填, desc/color 可选).
 *
 * @author Yanglf
 */
public record AccountLabelUpdateRequest(
        @NotBlank @Size(max = 64) String labelName,
        @Size(max = 255) String labelDesc,
        @Size(max = 16) String color
) {}
