package io.github.alablan.stoneplus.common.util;

import java.awt.Color;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 标签随机颜色生成 (process_label / account_label 等标签体系共用).
 * <p>
 * 原为 {@code ProcessLabelServiceImpl} 私有方法; 账号标签 findOrCreate (2026-10-13)
 * 出现第二处同语义调用, 按"同一语义 ≥2 处提共享"惯例提升为此工具.
 *
 * @author Yanglf
 */
public final class LabelColors {

    private LabelColors() {
    }

    /**
     * 随机生成标签颜色 (#RRGGBB): 固定饱和度/亮度的随机色相, 避免纯随机会出
     * 过暗/过灰/接近白色的"看不见"色.
     */
    public static String random() {
        float hue = ThreadLocalRandom.current().nextFloat();
        float saturation = 0.62f;
        float brightness = 0.55f;
        int rgb = Color.HSBtoRGB(hue, saturation, brightness);
        return String.format("#%06X", rgb & 0xFFFFFF);
    }
}
