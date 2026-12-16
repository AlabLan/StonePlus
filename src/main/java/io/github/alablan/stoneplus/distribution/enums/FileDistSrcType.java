package io.github.alablan.stoneplus.distribution.enums;

/**
 * 源类型 (SPEC_FILE_DISTRIBUTION §0.2): 发文件 / 发目录.
 * <p>
 * 目录模式 = 平台自动 tar 打包 → 传输 → 目标自动解包, 用户零命令 ——
 * 意图建模取代机制建模: 用户写错 tar 命令这类错误结构性消失.
 *
 * @author Yanglf
 */
public enum FileDistSrcType {
    FILE,
    DIR
}
