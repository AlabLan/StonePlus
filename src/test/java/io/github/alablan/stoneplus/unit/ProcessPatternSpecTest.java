package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ProcessPatternSpec} 单测 — 三组特征统一载体 (v2, 2026-09-22).
 * <p>
 * 重点锁定:
 * <ul>
 *     <li>fromEntity — 唯一组装入口, 防调用点参数漂移; exclude JSON 脏数据降级为未配置</li>
 *     <li>normalizeCwd — 尾部斜杠归一 (根目录 "/" 保留)</li>
 *     <li>matchesCwd 前缀目录语义 — 子目录命中 / 平级相似目录 ({@code /opt/app-backup}) 不命中 /
 *     realCwd 读不到不命中 (宁可失明不可误绑)</li>
 * </ul>
 *
 * @author Yanglf
 */
class ProcessPatternSpecTest {

    // ============== fromEntity 组装 ==============

    @Test
    void fromEntity_fullThreeColumns_assembled() {
        ProcessManaged e = new ProcessManaged();
        e.setMatchPatternsJson(JsonUtils.toJson(List.of("java", "-jar")));
        e.setExcludePatternsJson(JsonUtils.toJson(List.of("XX1")));
        e.setCwdPattern("/opt/myapp/");

        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(e);

        assertThat(spec.includes()).containsExactly("java", "-jar");
        assertThat(spec.excludes()).containsExactly("XX1");
        assertThat(spec.cwdPattern()).isEqualTo("/opt/myapp");
        assertThat(spec.hasCwdPattern()).isTrue();
    }

    @Test
    void fromEntity_nullExcludeAndCwd_treatedAsUnconfigured() {
        ProcessManaged e = new ProcessManaged();
        e.setMatchPatternsJson(JsonUtils.toJson(List.of("java")));
        // 存量数据: 两列 NULL → 与 v1 行为完全一致

        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(e);

        assertThat(spec.includes()).containsExactly("java");
        assertThat(spec.excludes()).isEmpty();
        assertThat(spec.cwdPattern()).isNull();
        assertThat(spec.hasCwdPattern()).isFalse();
    }

    @Test
    void fromEntity_corruptExcludeJson_degradesToUnconfigured() {
        // 排除特征 JSON 脏数据不阻塞匹配主流程 (降级方向与 cwd 读取失败一致)
        ProcessManaged e = new ProcessManaged();
        e.setMatchPatternsJson(JsonUtils.toJson(List.of("java")));
        e.setExcludePatternsJson("not-json");
        e.setCwdPattern(null);

        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(e);

        assertThat(spec.includes()).containsExactly("java");
        assertThat(spec.excludes()).isEmpty();
    }

    @Test
    void of_nullSafeAndNormalizes() {
        ProcessPatternSpec spec = ProcessPatternSpec.of(List.of("java"), null, " /opt/app/ ");
        assertThat(spec.excludes()).isEmpty();
        assertThat(spec.cwdPattern()).isEqualTo("/opt/app");
    }

    // ============== normalizeCwd ==============

    @Test
    void normalizeCwd_stripsTrailingSlashes_butKeepsRoot() {
        assertThat(ProcessPatternSpec.normalizeCwd("/opt/myapp/")).isEqualTo("/opt/myapp");
        assertThat(ProcessPatternSpec.normalizeCwd("/opt/myapp///")).isEqualTo("/opt/myapp");
        assertThat(ProcessPatternSpec.normalizeCwd("/")).isEqualTo("/");
        assertThat(ProcessPatternSpec.normalizeCwd("  ")).isNull();
        assertThat(ProcessPatternSpec.normalizeCwd(null)).isNull();
    }

    // ============== matchesCwd 前缀目录语义 (核心取舍) ==============

    @Test
    void matchesCwd_equalOrSubdirectory_hits() {
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp", "/opt/myapp")).isTrue();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp/sub/dir", "/opt/myapp")).isTrue();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp/", "/opt/myapp")).isTrue();
    }

    @Test
    void matchesCwd_similarSiblingPath_doesNotHit() {
        // contains 语义的致命缺陷: /opt/app 命中 /opt/app-backup — 前缀语义必须带边界 "/"
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp-backup", "/opt/myapp")).isFalse();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp-backup/run", "/opt/myapp")).isFalse();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myappx", "/opt/myapp")).isFalse();
    }

    @Test
    void matchesCwd_unreadableOrNull_doesNotHit() {
        // 定稿口径: realCwd 读不到 (无权限/其他用户/读取失败) → 不命中, 宁可失明不可误绑
        assertThat(ProcessPatternSpec.matchesCwd(null, "/opt/myapp")).isFalse();
        assertThat(ProcessPatternSpec.matchesCwd("", "/opt/myapp")).isFalse();
        assertThat(ProcessPatternSpec.matchesCwd("-", "/opt/myapp")).isFalse();
    }

    @Test
    void matchesCwd_unconfiguredPattern_neverCalled_butSafeFalse() {
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp", null)).isFalse();
    }
}
