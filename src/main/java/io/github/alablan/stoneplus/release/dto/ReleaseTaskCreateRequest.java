package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 创建即冻结请求 (SPEC_RELEASE_ROLLBACK_V2 §8, D14) — 试算确认后的完整计划.
 * <p>
 * 契约要点 (v2):
 * <ul>
 *     <li>{@code kind} 缺省 DEPLOY; 传 ROLLBACK 拒绝 (30_164, 回滚单只经
 *     {@code POST /release/tasks/{id}/rollback} 生成)</li>
 *     <li>{@code confirms} — 试算回显逐实例回传: 多命中确认后的<b>逐文件</b>子集
 *     ({@code multiHitConfirmed=true} + {@code files[].confirmedFiles} 冻结,
 *     D7 pattern 降维) 或单命中/新增文件的实况清单 (仅用于终解析漂移比对)。
 *     终解析重探与回传不一致 / 未确认多命中 / 未解析 → 30_167</li>
 *     <li><b>批次自动划分</b> (P10): 批次 = 发布单元 (服务集×集群), 按实例的集群
 *     归属自动分批, 用户不再手划; 单元间并行推进, 无人工闸门 (2026-11-25 简化删除)</li>
 *     <li>{@code rollingIntervalSeconds} ∈ {0,15,30,60,120,300} (I13), 缺省 0 =
 *     批内并行; {@code verifyProbeCount} 缺省取
 *     {@code stone-plus.release.verify-probe-count}</li>
 *     <li>{@code stopMode} / {@code stopObserveSeconds} 可空 — 空 = 跟随系统默认
 *     (优雅停止 / {@code stop-observe-seconds}); 显式值随单冻结, 执行期按单覆盖</li>
 * </ul>
 *
 * @param serviceId               服务集
 * @param artifactId              目标版本包 (须 FINALIZED 且 file_count ≥ 1, I10)
 * @param kind                    DEPLOY (缺省) / ROLLBACK (拒绝)
 * @param name                    发布单名 (可空, 缺省回退展示)
 * @param scope                   范围 (三档, 与试算同构)
 * @param placementDefault        包级落位默认 ({targetDirs[]}; 逐文件覆盖在 confirms)
 * @param confirms                逐实例试算确认回传 (可空 = 全部无确认)
 * @param verifyProbeCount        VERIFY 连续 probe 次数 (缺省取配置)
 * @param rollingIntervalSeconds  批内滚动间隔秒 (I13 档位)
 * @param stopMode                停止类型 GRACEFUL/FORCE (空 = 跟随默认优雅)
 * @param stopObserveSeconds      停止后观察窗秒 0/1-120 (空 = 跟随配置)
 * @author Yanglf
 */
public record ReleaseTaskCreateRequest(
        @NotBlank String serviceId,
        @NotBlank String artifactId,
        ReleaseTaskKind kind,
        String name,
        @NotNull ReleasePreviewRequest.ScopeSpec scope,
        PlacementSpec placementDefault,
        List<InstanceConfirm> confirms,
        Integer verifyProbeCount,
        Integer rollingIntervalSeconds,
        ReleaseStopMode stopMode,
        Integer stopObserveSeconds
) {

    public ReleaseTaskCreateRequest {
        if (confirms == null) {
            confirms = List.of();
        }
    }

    /**
     * 逐实例试算确认回传 (v2 逐文件): files[] 每包内文件一项.
     */
    public record InstanceConfirm(String processId, List<FileConfirm> files,
                                  boolean multiHitConfirmed) {
    }

    /**
     * 单文件确认: fileName = 包内文件名; targetDir = 文件级覆盖目录 (空 = 包级);
     * patterns = 文件级 pattern (空 = 按文件名精确匹配, 前端显式下发 v1 契约);
     * confirmedFiles = 多命中确认清单 (空 = 无多命中).
     */
    public record FileConfirm(String fileName, String targetDir,
                              List<String> patterns, List<String> confirmedFiles) {
    }
}
