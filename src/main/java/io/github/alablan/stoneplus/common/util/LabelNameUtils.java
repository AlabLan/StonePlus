package io.github.alablan.stoneplus.common.util;

import java.util.Locale;

/**
 * 标签名规范化工具 (host_label / account_label / process_label 三套标签体系共用).
 * <p>
 * 规则: 统一 {@code trim} 首尾空白 + 转小写 ({@link Locale#ROOT}, 避免土耳其等
 * locale 的 {@code i} 大小写特例). 防止用户创建 {@code mysql} 又创建 {@code MYSQL}
 * 这种大小写变体标签导致混乱 (2026-08-28 决策: 统一规范为小写).
 * <p>
 * 存储侧: 唯一键 {@code uk_label_name} 在 MySQL {@code utf8mb4_general_ci} /
 * {@code utf8mb4_0900_ai_ci} 等 ci collation 下本身大小写不敏感, 业务层转小写后
 * 唯一性校验 (eq) 与 DB 唯一键双重兜底.
 *
 * @author Yanglf
 */
public final class LabelNameUtils {

    private LabelNameUtils() {
    }

    /**
     * 规范化标签名: 去首尾空白 + 全小写.
     *
     * @return 规范化后的名称; 入参为 {@code null} 时返回 {@code null}
     *         (空白串会被 trim 成空串, 必填校验由调用方负责)
     */
    public static String normalize(String name) {
        if (name == null) {
            return null;
        }
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
