package io.github.alablan.stoneplus.process.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 更新服务标签 Request.
 *
 * @author Yanglf
 */
public record ProcessLabelUpdateRequest(
        @NotBlank @Size(max = 64) String labelName,
        @Size(max = 255) String labelDesc,
        @Size(max = 16) String color
) {}
