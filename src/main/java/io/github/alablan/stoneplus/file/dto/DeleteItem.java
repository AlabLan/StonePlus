package io.github.alablan.stoneplus.file.dto;

/**
 * 待删条目 (删除预览清单).
 *
 * @param path      条目路径
 * @param directory 是否目录
 * @param size      字节数 (目录为 0)
 * @param depth     相对根的层级 (前端缩进展示)
 * @author Yanglf
 */
public record DeleteItem(String path, boolean directory, long size, int depth) {
}
