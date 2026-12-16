package io.github.alablan.stoneplus.file.dto;

/**
 * 上传结果.
 *
 * @param name      sanitize 后的最终文件名
 * @param path      远端落点 (canonical)
 * @param size      写入字节数
 * @param md5       远端 md5 (md5sum 不可用时为 null)
 * @author Yanglf
 */
public record UploadResult(String name, String path, long size, String md5) {
}
