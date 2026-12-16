package io.github.alablan.stoneplus.restart.dto;

import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest.ScopeSpec;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 重启单创建请求 (SPEC_RESTART §5) — 发版创建契约的裁剪版:
 * 无 artifactId/placementDefault/confirms (重启不动文件), 其余对齐.
 * <p>
 * {@code scope} 三档与发版同构 (同源 {@code ReleaseScopeResolver});
 * {@code rollingIntervalSeconds} ∈ {0,15,30,60,120,300}, 缺省 0 = 批内并行;
 * {@code verifyProbeCount} 缺省取 {@code stone-plus.release.verify-probe-count};
 * {@code stopMode} / {@code stopObserveSeconds} 可空 — 空 = 跟随系统默认.
 *
 * @param serviceId               服务集
 * @param name                    重启单名 (可空, 缺省回退「服务集名 重启」)
 * @param scope                   范围 (三档)
 * @param verifyProbeCount        VERIFY 连续 probe 次数 (缺省取配置)
 * @param rollingIntervalSeconds  批内滚动间隔秒 (档位校验)
 * @param stopMode                停止类型 GRACEFUL/FORCE (空 = 跟随默认优雅)
 * @param stopObserveSeconds      停止后观察窗秒 0/1-120 (空 = 跟随配置)
 * @author Yanglf
 */
public record RestartTaskCreateRequest(
        @NotBlank String serviceId,
        String name,
        @NotNull ScopeSpec scope,
        Integer verifyProbeCount,
        Integer rollingIntervalSeconds,
        ReleaseStopMode stopMode,
        Integer stopObserveSeconds
) {
}
