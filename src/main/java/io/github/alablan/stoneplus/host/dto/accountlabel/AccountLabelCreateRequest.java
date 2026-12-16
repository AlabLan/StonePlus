package io.github.alablan.stoneplus.host.dto.accountlabel;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 创建账号标签 Request.
 * <p>
 * 字段白名单: labelName / labelDesc / color, 不含审计字段.
 *
 * @author Yanglf
 */
public record AccountLabelCreateRequest(
        @NotBlank @Size(max = 64) String labelName,
        @Size(max = 255) String labelDesc,
        @Size(max = 16) String color
) {}
