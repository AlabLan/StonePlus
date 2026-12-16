package io.github.alablan.stoneplus.release.support;

import lombok.experimental.UtilityClass;

import java.util.regex.Pattern;

/**
 * 制品文件名 / 版本号纯函数 (SPEC_RELEASE_ROLLBACK §5.3) —
 * 共存检测的比对键与类冲突判定.
 * <p>
 * 两件事:
 * <ol>
 *     <li>{@link #baseName(String)} — 剥版本号基名 (共存检测的比对键).</li>
 *     <li>{@link #isClassConflict(String, String)} — 同目录两个文件的「类冲突」判定:
 *     同扩展名且基名同族 (相等或互为连字符前缀, 如 {@code log4j-core} 与
 *     {@code log4j-core-jdk8} — 同一库的变体 jar, 同时留在 classpath 是经典事故).</li>
 * </ol>
 *
 * <h2>版本号识别规则</h2>
 * 文件名 = 基名 + (版本段) + 扩展名. 剥离规则 (全部按「最后一个连字符段」判定):
 * <ul>
 *     <li>最后一段以数字开头 ({@code 2.18.0} / {@code 1.0-SNAPSHOT} / {@code 2.1.0.RELEASE})
 *     → 该段是版本号, 剩余是基名</li>
 *     <li>最后一段不以数字开头 ({@code plain} / {@code final}) → 无版本号, 全名即基名</li>
 *     <li>整名以数字开头且无连字符 ({@code 2.18.0.jar}) → 无基名, 视为无版本号 (防剥空)</li>
 * </ul>
 * <p>
 * {@code derivePattern()} 已随 D6 删除 (DESIGN_RELEASE_PLACEMENT_UX §3.6):
 * pattern 缺省 = 新包名精确匹配, UI 灰显建议由前端 {@code suggestPattern} 生成
 * (纯输入便利, 非落位判定规则 — 两侧边界各自单测, 不互相要求一致).
 *
 * @author Yanglf
 */
@UtilityClass
public class ArtifactVersionNames {

    /** 连字符边界: 匹配 "基名-版本段" 中间的那个连字符 (版本段以数字开头的最后一次出现) */
    private static final Pattern VERSION_BOUNDARY = Pattern.compile("^(.+)-(\\d.*)$");

    /**
     * 剥版本号基名 (共存检测比对键): {@code log4j-core-2.18.0.jar → log4j-core},
     * {@code app.jar → app}. 无扩展名按全名处理. null/blank → null.
     */
    public String baseName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        String name = (dot > 0 && dot < fileName.length() - 1) ? fileName.substring(0, dot) : fileName;
        String base = stripBaseOf(name);
        return base != null ? base : name;
    }

    /**
     * 类冲突判定 (共存检测 / §5.3 coExistWarn): 两个文件同扩展名, 且剥版本号基名
     * 「同族」— 基名相等, 或一方是另一方按连字符的前缀 ({@code log4j-core-2.18.0.jar}
     * 与 {@code log4j-core-jdk8-2.17.1.jar} 基名 {@code log4j-core} vs {@code log4j-core-jdk8}
     * → 前缀关系 → 判出类冲突). 前缀放宽是刻意的: 变体 jar (jdk8/android/classifier) 是
     * warning 不是 blocker, 宁可多提示.
     */
    public boolean isClassConflict(String nameA, String nameB) {
        if (nameA == null || nameB == null || nameA.equals(nameB)) {
            return false;
        }
        if (!sameExtension(nameA, nameB)) {
            return false;
        }
        String baseA = baseName(nameA);
        String baseB = baseName(nameB);
        if (baseA == null || baseB == null) {
            return false;
        }
        return baseA.equals(baseB) || baseA.startsWith(baseB + "-") || baseB.startsWith(baseA + "-");
    }

    /** 名字部分剥版本段: 有版本号返回基名, 无版本号返回 null */
    private String stripBaseOf(String name) {
        var m = VERSION_BOUNDARY.matcher(name);
        if (!m.matches()) {
            return null;
        }
        String base = m.group(1);
        // 基名剥空 (整名以数字开头, 如 "2.18.0") → 不当版本号处理
        return base.isBlank() ? null : base;
    }

    private boolean sameExtension(String a, String b) {
        int dotA = a.lastIndexOf('.');
        int dotB = b.lastIndexOf('.');
        String extA = dotA < 0 ? "" : a.substring(dotA);
        String extB = dotB < 0 ? "" : b.substring(dotB);
        return extA.equalsIgnoreCase(extB);
    }
}
