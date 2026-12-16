package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PlacementSpecValidator} 单测 (DESIGN_RELEASE_PLACEMENT_UX §3.1/§3.3):
 * 单值 targetDir 校验 / 双入口 (validateRequired vs validateOptional) /
 * joinDir null 兜底 / 逐文件计划 artifactFile/patterns/confirmedFiles 合法性.
 *
 * @author Yanglf
 */
class PlacementSpecValidatorTest {

    // ---- validateRequired (probe/preview/创建冻结) ----

    @Test
    void nullSpec_rejected() {
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlacementSpecValidator.validateOptional(null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void missingTargetDir_requiredRejected_optionalAllowed() {
        // 必填入口: null → 10_001「请先填写落位目录」
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec(null, List.of())))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先填写落位目录");
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec("   ", List.of())))
                .hasMessageContaining("请先填写落位目录");
        // 可选入口 (回滚 RESTORE 行): 允许 null
        assertThat(PlacementSpecValidator.validateOptional(
                new PlacementSpec(null, List.of()))).isNotNull();
    }

    @Test
    void targetDir_rules() {
        // .. 逃出部署路径子树 → 拒
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec("../elsewhere", List.of())))
                .hasMessageContaining("..");
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec("lib/../../x", List.of())))
                .hasMessageContaining("..");
        // 整条 "." = deploy_path 根 → 放行; 内嵌 . 段 → 拒
        assertThat(PlacementSpecValidator.validateRequired(
                new PlacementSpec(".", List.of()))).isNotNull();
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec("lib/./x", List.of())))
                .hasMessageContaining(".");
        // 双斜杠 → 拒; 绝对路径 → 放行; 归一: trim
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(
                new PlacementSpec("a//b", List.of()))).hasMessageContaining("空段");
        assertThat(PlacementSpecValidator.validateRequired(
                new PlacementSpec("/opt/app/lib", List.of()))).isNotNull();
        assertThat(PlacementSpecValidator.validateRequired(
                new PlacementSpec("  lib  ", List.of())).targetDir()).isEqualTo("lib");
    }

    // ---- 逐文件计划 ----

    @Test
    void filePlacement_missingArtifactFile_rejected() {
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("  ", null, List.of(), List.of())))))
                .hasMessageContaining("artifactFile");
    }

    @Test
    void filePlacement_targetDirValidated() {
        assertThat(PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", "WEB-INF/lib", List.of(), List.of())))))
                .isNotNull();
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", "../x", List.of(), List.of())))))
                .hasMessageContaining("..");
    }

    @Test
    void filePlacement_patterns_rules() {
        // 裸 *
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null, List.of("*"), List.of())))))
                .hasMessageContaining("裸 *");
        // 绝对路径 / 含 /
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null, List.of("/opt/*.jar"), List.of())))))
                .hasMessageContaining("绝对路径");
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null, List.of("dir/*.jar"), List.of())))))
                .hasMessageContaining("/");
        // 合法通配
        assertThat(PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null,
                        List.of("app-*.jar"), List.of()))))).isNotNull();
    }

    @Test
    void filePlacement_confirmedFiles_mustBePlainNames() {
        assertThat(PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null, List.of(),
                        List.of("app-2.0.0.jar")))))).isNotNull();
        assertThatThrownBy(() -> PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(new FilePlacement("a.jar", null, List.of(),
                        List.of("a/b.jar"))))))
                .hasMessageContaining("纯文件名");
    }

    @Test
    void filePlacement_multiFiles_ok() {
        assertThat(PlacementSpecValidator.validateRequired(new PlacementSpec(
                "lib", List.of(
                        new FilePlacement("app-2.0.0.jar", null,
                                List.of("app-*.jar"), List.of()),
                        new FilePlacement("app.jar", "app/lib", List.of(), List.of())))))
                .isNotNull();
    }

    // ---- joinDir null 兜底 (§3.3: 单值目录为空等价 ".", 仅回滚恢复行出现) ----

    @Test
    void joinDir_nullOrBlankOrDot_returnsDeployPath_noNPE() {
        assertThat(PlacementResolver.joinDir("/app/order", null)).isEqualTo("/app/order");
        assertThat(PlacementResolver.joinDir("/app/order", "  ")).isEqualTo("/app/order");
        assertThat(PlacementResolver.joinDir("/app/order", ".")).isEqualTo("/app/order");
        assertThat(PlacementResolver.joinDir("/app/order", "lib")).isEqualTo("/app/order/lib");
        assertThat(PlacementResolver.joinDir("/app/order", "/opt/lib")).isEqualTo("/opt/lib");
    }

    // ---- 语法规则出口 (PlacementOverrides 共用的不抛形态) ----

    @Test
    void checkTargetDirSyntax_problemOrNull() {
        assertThat(PlacementSpecValidator.checkTargetDirSyntax("lib", "落位目录")).isNull();
        assertThat(PlacementSpecValidator.checkTargetDirSyntax(".", "落位目录")).isNull();
        assertThat(PlacementSpecValidator.checkTargetDirSyntax("../x", "落位目录")).contains("..");
        assertThat(PlacementSpecValidator.checkTargetDirSyntax(null, "落位目录")).contains("不能为空");
        assertThat(PlacementSpecValidator.checkPatternSyntax("app-*.jar", "a.jar")).isNull();
        assertThat(PlacementSpecValidator.checkPatternSyntax("*", "a.jar")).contains("裸 *");
        assertThat(PlacementSpecValidator.checkPatternSyntax("a/b", "a.jar")).contains("/");
    }
}
