package io.github.alablan.stoneplus.release.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ArtifactVersionNames} 纯函数单测 (SPEC_RELEASE_ROLLBACK §11:
 * 剥版本号基名 / 类冲突判族 — 版本号文件名 / 固定名 / 无版本号 / 多连字符名).
 * derivePattern 已随 D6 删除 (pattern 缺省 = 新包名精确匹配; UI 灰显建议
 * 由前端 suggestPattern 生成, 边界在前端单测锁).
 *
 * @author Yanglf
 */
class ArtifactVersionNamesTest {

    // ---- baseName (共存检测比对键) ----

    @Test
    void baseName_stripsVersionKeepsBase() {
        assertThat(ArtifactVersionNames.baseName("log4j-core-2.18.0.jar")).isEqualTo("log4j-core");
        assertThat(ArtifactVersionNames.baseName("log4j-core-jdk8-2.17.1.jar")).isEqualTo("log4j-core-jdk8");
        assertThat(ArtifactVersionNames.baseName("app.jar")).isEqualTo("app");
        assertThat(ArtifactVersionNames.baseName("noext-1.2")).isEqualTo("noext");
    }

    // ---- isClassConflict (§5.3 共存检测判族) ----

    @Test
    void classConflict_sameBaseDifferentVersions_true() {
        assertThat(ArtifactVersionNames.isClassConflict("log4j-core-2.18.0.jar", "log4j-core-2.17.1.jar"))
                .isTrue();
    }

    @Test
    void classConflict_variantFamily_prefixRelation_true() {
        // 基名前缀关系 (log4j-core vs log4j-core-jdk8): 同一库的变体 jar → 类冲突
        assertThat(ArtifactVersionNames.isClassConflict("log4j-core-2.18.0.jar", "log4j-core-jdk8-2.17.1.jar"))
                .isTrue();
        // 反向同样判出
        assertThat(ArtifactVersionNames.isClassConflict("my-lib-jdk8-1.0.jar", "my-lib-2.0.jar"))
                .isTrue();
    }

    @Test
    void classConflict_unrelatedOrDifferentExt_false() {
        // 无关基名
        assertThat(ArtifactVersionNames.isClassConflict("app-2.0.jar", "worker-1.0.jar")).isFalse();
        // 扩展名不同不算 (jar vs war 分属不同加载语境)
        assertThat(ArtifactVersionNames.isClassConflict("log4j-core-2.18.0.jar", "log4j-core-2.18.0.war"))
                .isFalse();
        // 同名文件 (不可能出现在同目录, 防御性 false)
        assertThat(ArtifactVersionNames.isClassConflict("app.jar", "app.jar")).isFalse();
        assertThat(ArtifactVersionNames.isClassConflict(null, "app.jar")).isFalse();
    }
}
