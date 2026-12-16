package io.github.alablan.stoneplus.file.dto;

/**
 * PUT /files/content 响应.
 *
 * @param md5  保存后的新 md5 (前端可刷新 baseline)
 * @param size 保存后的字节数
 * @author Yanglf
 */
public record SaveContentResponse(String md5, long size) {
}
