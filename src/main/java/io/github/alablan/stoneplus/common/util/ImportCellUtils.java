package io.github.alablan.stoneplus.common.util;

import java.util.Arrays;
import java.util.List;

/**
 * Excel 导入多值列拆分工具 (账号导入 / 服务导入共用).
 * <p>
 * 原为 {@code ProcessImportServiceImpl} 私有方法; 账号导入加标签列 (2026-10-13) 时
 * 出现第二处同语义调用, 按"同一语义 ≥2 处提共享"惯例提升为此工具.
 *
 * @author Yanglf
 */
public final class ImportCellUtils {

    /** 多值列分隔符: 半角 + 全角分号 (中文输入法高发) */
    public static final String MULTI_VALUE_SEPARATOR = "[;；]";

    private ImportCellUtils() {
    }

    /**
     * 多值列拆分: 半角/全角分号分隔 → 每段 strip (覆盖全角空格 U+3000 / NBSP) → 过滤空段.
     * <p>
     * 中间空格保留 (特征/标签可能真的含空格, 过度清洗篡改用户意图).
     *
     * @param raw 单元格原始文本, 可为 {@code null}
     * @return 拆分结果, 永不为 {@code null} (无内容时返回空列表)
     */
    public static List<String> splitMultiValue(String raw) {
        if (raw == null) {
            return List.of();
        }
        return Arrays.stream(raw.split(MULTI_VALUE_SEPARATOR))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
