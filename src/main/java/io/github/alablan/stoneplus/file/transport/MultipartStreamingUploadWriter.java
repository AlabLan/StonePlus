package io.github.alablan.stoneplus.file.transport;

import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * multipart 上传的流式写入实现 (v1 默认).
 * <p>
 * {@code Write|Create|Truncate} 覆盖写: 保留 inode 与原有属主/权限 —
 * "删了重建"会静默把属主改成登录账号, 是生产配置文件的隐形事故 (SPEC §4.6 硬约束 1).
 * <p>
 * 写入中途失败时<b>不回滚不清理</b>: 覆盖写一旦 truncate, 远端原文件已不可恢复,
 * 此时"清理"只会造成更大的语义混乱; 残留部分文件由审计记录 + 用户重传兜底.
 *
 * @author Yanglf
 */
@Component
public class MultipartStreamingUploadWriter implements StreamingUploadWriter {

    /** SFTP 写缓冲 */
    private static final int SFTP_BUFFER_SIZE = 32 * 1024;
    /** 复制缓冲 */
    private static final int COPY_BUFFER_SIZE = 8 * 1024;

    @Override
    public long write(InputStream in, RemoteFileTransport transport, String targetPath) throws IOException {
        try (InputStream source = in;
             OutputStream out = transport.write(targetPath, SFTP_BUFFER_SIZE,
                     List.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
            byte[] buf = new byte[COPY_BUFFER_SIZE];
            long total = 0;
            int n;
            while ((n = source.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
            }
            out.flush();
            return total;
        }
    }
}
