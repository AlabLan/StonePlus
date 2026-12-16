package io.github.alablan.stoneplus.file.transport;

import java.io.IOException;
import java.io.InputStream;

/**
 * 上传流写入抽象 — v1 multipart 与未来 octet-stream 自定义流式之间的接口边界
 * (SPEC_FILE_MANAGEMENT §4.3.4).
 * <p>
 * 业务校验 / PathGuard / 文件名 sanitize / 错误码转换 / 审计全部位于 Service 层;
 * 将来切 {@code application/octet-stream} 时只动 Controller 入口与实现类,
 * 本接口契约不变.
 *
 * @author Yanglf
 */
public interface StreamingUploadWriter {

    /**
     * 把输入流写到远端目标路径.
     * <p>
     * 实现必须流式复制 (8KB 级 buffer), <b>禁止</b> {@code readAllBytes()} /
     * {@code transferTo(File)} — 3GB 进堆直接 OOM (SPEC §4.3.2 关键约束 1).
     *
     * @param in         上传内容流 (实现负责关闭)
     * @param transport  已认证的 SFTP 通道
     * @param targetPath 已过 PathGuard 的目标路径 (含文件名)
     * @return 实际写入字节数
     * @throws IOException SFTP 写入失败 (翻译成三要素文案是调用方职责)
     */
    long write(InputStream in, RemoteFileTransport transport, String targetPath) throws IOException;
}
