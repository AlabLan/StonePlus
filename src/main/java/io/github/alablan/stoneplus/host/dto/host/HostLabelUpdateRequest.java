package io.github.alablan.stoneplus.host.dto.host;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 更新主机标签 Request.
 *
 * @author Yanglf
 */
public record HostLabelUpdateRequest(
        @NotBlank @Size(max = 64) String labelName,
        @Size(max = 255) String labelDesc,
        @Size(max = 16) String color
) {}
