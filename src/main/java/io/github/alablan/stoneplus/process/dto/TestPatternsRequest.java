package io.github.alablan.stoneplus.process.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 实时测试特征 Request (v2 三组特征).
 * <p>
 * 字段白名单: {@code patterns} (必填包含特征) + {@code excludePatterns} / {@code cwdPattern}
 * (可选). 主机 / 账号 / 业务态由 path 参数 {@code id} 查 {@code process_managed} 自动取.
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §3.5} — 用户调特征 UI 流程.
 *
 * @author Yanglf
 */
public record TestPatternsRequest(
        @NotEmpty List<@NotBlank @Size(max = 512) String> patterns,
        List<@NotBlank @Size(max = 512) String> excludePatterns,
        @Size(max = 512) String cwdPattern
) {}
