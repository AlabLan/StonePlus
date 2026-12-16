package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.Conflict;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.FileOverride;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.InstanceOverride;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PlacementOverrides} 纯函数单测 (DESIGN_RELEASE_PLACEMENT_UX §3.3):
 * 一致性扫描 (coalesce 生效目录全等 + 语法校验) / 冻结合并 —
 * create / probe / resolveRow 三处共用的同一套规则.
 *
 * @author Yanglf
 */
class PlacementOverridesTest {

    private static final List<FilePlacement> BASE = List.of(
            new FilePlacement("app-2.0.0.jar", null, List.of("app-*.jar"), List.of()),
            new FilePlacement("commons-lang-3.13.jar", null, List.of(), List.of()));

    private static InstanceOverride inst(String pid, FileOverride... files) {
        return new InstanceOverride(pid, List.of(files), false);
    }

    private static FileOverride dir(String fileName, String targetDir) {
        return new FileOverride(fileName, targetDir, null, null);
    }

    // ---- validateConsistency: 生效目录全等 (null = 跟随全局, 混合即冲突) ----

    @Test
    void consistency_allFollowGlobal_ok() {
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", dir("app-2.0.0.jar", null), dir("commons-lang-3.13.jar", null))),
                "lib");
        assertThat(out).isEmpty();
    }

    @Test
    void consistency_uniformOverride_ok() {
        // 整台覆盖 (D4): 每个文件同一个目录, 与全局不同也合法
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", dir("app-2.0.0.jar", "WEB-INF/lib"),
                        dir("commons-lang-3.13.jar", "WEB-INF/lib"))),
                "lib");
        assertThat(out).isEmpty();
    }

    @Test
    void consistency_mixedNullAndOverride_conflictNamed() {
        // 关键缺口: 部分文件覆盖 lib2、部分 null (跟随全局 lib) —
        // 只比非空值会漏检, 同机文件实际落两个目录
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", dir("app-2.0.0.jar", "lib2"),
                        dir("commons-lang-3.13.jar", null))),
                "lib");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).processId()).isEqualTo("p1");
        assertThat(out.get(0).reason()).contains("多个值").contains("lib").contains("lib2");
    }

    @Test
    void consistency_conflictingOverrides_conflict() {
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", dir("app-2.0.0.jar", "lib"),
                        dir("commons-lang-3.13.jar", "WEB-INF/lib"))),
                "lib");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).reason()).contains("多个值");
    }

    @Test
    void consistency_conflictIsolatedPerInstance() {
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(
                        inst("p1", dir("app-2.0.0.jar", "lib"), dir("commons-lang-3.13.jar", "WEB-INF/lib")),
                        inst("p2", dir("app-2.0.0.jar", "WEB-INF/lib"),
                                dir("commons-lang-3.13.jar", "WEB-INF/lib"))),
                "lib");
        // p1 冲突, p2 合法覆盖 — 逐实例独立点名
        assertThat(out).hasSize(1);
        assertThat(out.get(0).processId()).isEqualTo("p1");
    }

    // ---- validateConsistency: 语法校验 (补 confirms 绕过 Validator 的现存缺口) ----

    @Test
    void consistency_targetDirSyntax_rejected() {
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", dir("app-2.0.0.jar", "../etc"),
                        dir("commons-lang-3.13.jar", "../etc"))),
                "lib");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).reason()).contains("..");
    }

    @Test
    void consistency_patternSyntax_rejected() {
        List<Conflict> out = PlacementOverrides.validateConsistency(
                List.of(inst("p1", new FileOverride("app-2.0.0.jar", "lib", List.of("*"), null),
                        dir("commons-lang-3.13.jar", "lib"))),
                "lib");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).reason()).contains("裸 *");
    }

    @Test
    void consistency_nullOrEmptyConfirm_skipped() {
        assertThat(PlacementOverrides.validateConsistency(
                List.of(new InstanceOverride("p1", List.of(), false)), "lib")).isEmpty();
    }

    // ---- merge: 包级缺省 + 逐文件覆盖 → 冻结计划 ----

    @Test
    void merge_noOverride_keepsBase() {
        List<FilePlacement> out = PlacementOverrides.merge(BASE, List.of(), false);
        assertThat(out).isEqualTo(BASE);
    }

    @Test
    void merge_overrideAppliesTargetDirAndPatterns() {
        List<FilePlacement> out = PlacementOverrides.merge(BASE,
                List.of(new FileOverride("app-2.0.0.jar", "WEB-INF/lib",
                        List.of("app-1.*.jar"), null)), false);
        assertThat(out.get(0).targetDir()).isEqualTo("WEB-INF/lib");
        assertThat(out.get(0).patterns()).containsExactly("app-1.*.jar");
        assertThat(out.get(1)).isEqualTo(BASE.get(1));   // 未覆盖文件原样
    }

    @Test
    void merge_confirmedFiles_frozenOnlyWhenMultiHitConfirmed() {
        FileOverride withList = new FileOverride("app-2.0.0.jar", null, null,
                List.of("app-1.9.0.jar"));
        // multiHitConfirmed=false → 确认清单不冻结 (D7 语义)
        assertThat(PlacementOverrides.merge(BASE, List.of(withList), false)
                .get(0).confirmedFiles()).isEmpty();
        // multiHitConfirmed=true → 冻结
        assertThat(PlacementOverrides.merge(BASE, List.of(withList), true)
                .get(0).confirmedFiles()).containsExactly("app-1.9.0.jar");
    }

    @Test
    void merge_blankOverrideValues_fallBackToBase() {
        List<FilePlacement> out = PlacementOverrides.merge(BASE,
                List.of(new FileOverride("app-2.0.0.jar", "  ", List.of(), null)), false);
        assertThat(out.get(0).targetDir()).isNull();
        assertThat(out.get(0).patterns()).containsExactly("app-*.jar");   // pattern 覆盖空表 = 跟随缺省
    }

    @Test
    void merge_illegalSyntax_throws10_001() {
        // 绕过前置扫描的调用点兜底再拦一道
        assertThatThrownBy(() -> PlacementOverrides.merge(BASE,
                List.of(new FileOverride("app-2.0.0.jar", "../x", null, null)), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("..");
        assertThatThrownBy(() -> PlacementOverrides.merge(BASE,
                List.of(new FileOverride("app-2.0.0.jar", "lib", List.of("a/b"), null)), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("/");
    }
}
