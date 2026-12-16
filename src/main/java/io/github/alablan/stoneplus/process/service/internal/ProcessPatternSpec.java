package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.List;

/**
 * 三组特征的统一载体 (v2, 2026-09-22) — 所有特征匹配调用点统一从 entity 组装本对象,
 * 避免"有的调用点传了排除、有的没传"的参数漂移.
 *
 * <h2>三组特征与语义</h2>
 * <ul>
 *     <li>{@code includes} 包含特征 (必填, 原 match_patterns): 每个都必须出现在进程 cmdline
 *     所在的 ps 行上, 远端链式 {@code grep} AND 关系;</li>
 *     <li>{@code excludes} 排除特征 (可空): 每个都必须<strong>不</strong>出现在 ps 行上,
 *     远端链式 {@code grep -v} — 与包含特征镜像;</li>
 *     <li>{@code cwdPattern} 工作目录特征 (可空单值): 进程真实工作目录
 *     (readlink /proc/&lt;pid&gt;/cwd) 等于该目录或位于其下 (前缀目录语义),
 *     Java 侧后过滤 — ps 的 cwd 列不可靠, 见 {@link #matchesCwd}.</li>
 * </ul>
 *
 * <h2>为何单值 cwdPattern</h2>
 * 不同目录即不同服务, 多目录 OR 语义没有真实场景 (定稿决策 2026-09-22).
 *
 * @author Yanglf
 */
public record ProcessPatternSpec(
        List<String> includes,
        List<String> excludes,
        String cwdPattern
) {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    /**
     * 从 entity 三列组装 (唯一组装入口 — 调用点不得自行拼装, 防漂移).
     * <p>
     * exclude_patterns JSON 解析失败按未配置处理 (存量脏数据不阻塞匹配主流程,
     * 与 cwd 读取失败的降级方向一致); cwdPattern 归一化见 {@link #normalizeCwd}.
     */
    public static ProcessPatternSpec fromEntity(ProcessManaged entity) {
        List<String> includes = JsonUtils.fromJson(entity.getMatchPatternsJson(), STRING_LIST_TYPE);
        List<String> excludes = entity.getExcludePatternsJson() == null
                ? List.of()
                : JsonUtils.fromJson(entity.getExcludePatternsJson(), STRING_LIST_TYPE);
        return of(includes, excludes, entity.getCwdPattern());
    }

    /**
     * 请求侧组装工厂 (DTO → spec): excludes null 安全, cwdPattern 归一化.
     * 校验 (includes 非空 / 包含∩排除为空 / cwd 绝对路径) 由 Service 层负责, 本工厂不做.
     */
    public static ProcessPatternSpec of(List<String> includes, List<String> excludes, String cwdPattern) {
        return new ProcessPatternSpec(
                includes == null ? List.of() : includes,
                excludes == null ? List.of() : excludes,
                normalizeCwd(cwdPattern));
    }

    /** 全部未配置时的空 spec (仅测试/降级场景使用; 正常业务 includes 必填) */
    public static ProcessPatternSpec empty() {
        return new ProcessPatternSpec(List.of(), List.of(), null);
    }

    /**
     * 工作目录特征归一化: 去尾部 {@code /} (根目录 {@code /} 保留), 空白转 null.
     * <p>
     * 只做尾部归一, 不解析符号链接 — 用户填什么就用什么, 匹配靠前缀语义兜软链差异
     * (readlink /proc 返回的是软链解析后的真实路径).
     */
    public static String normalizeCwd(String cwdPattern) {
        if (cwdPattern == null) return null;
        String trimmed = cwdPattern.trim();
        if (trimmed.isEmpty()) return null;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /**
     * 工作目录前缀语义判定: {@code realCwd == cwdPattern || realCwd.startsWith(cwdPattern + "/")}.
     * <p>
     * <strong>为什么不是 contains</strong>: {@code /opt/app} 会命中 {@code /opt/app-backup} 下的进程,
     * 重现"XX 特征查出 XX1"同类误匹配 — 特征匹配 v2 要解决的就是这类问题, 路径匹配不得再引入.
     * <strong>为什么不是完全相等</strong>: readlink /proc/pid/cwd 返回软链解析后的真实路径,
     * 用户填软链路径必失配; 且进程可能从部署目录的子目录启动.
     * <p>
     * 刻意从严: {@code realCwd} 为 null (无权限读 / 进程属其他用户 / 读取失败) → <strong>不命中</strong>.
     * 宁可失明不可误绑 — 与 {@code ProcessPatternMatcher} 剔除僵尸行的取舍同哲学
     * (定稿决策 2026-09-22: 读不到 cwd 说明大概率不是所选用户的进程).
     *
     * @param realCwd    /proc 权威工作目录 (可为 null)
     * @param cwdPattern 归一化后的配置目录 (null = 未配置, 本方法不被调用)
     */
    public static boolean matchesCwd(String realCwd, String cwdPattern) {
        if (realCwd == null || cwdPattern == null) return false;
        String normalized = normalizeCwd(realCwd);
        String pattern = normalizeCwd(cwdPattern);
        if (normalized == null || pattern == null) return false;
        return normalized.equals(pattern) || normalized.startsWith(pattern + "/");
    }

    /** 是否配置了工作目录特征 (调用方据此决定是否条件式补读 /proc cwd) */
    public boolean hasCwdPattern() {
        return cwdPattern != null;
    }
}
