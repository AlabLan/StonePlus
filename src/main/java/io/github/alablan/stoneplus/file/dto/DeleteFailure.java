package io.github.alablan.stoneplus.file.dto;

/**
 * 单条删除失败.
 *
 * @param path   失败路径
 * @param reason 三要素失败文案 (远端原始错误)
 * @author Yanglf
 */
public record DeleteFailure(String path, String reason) {
}
