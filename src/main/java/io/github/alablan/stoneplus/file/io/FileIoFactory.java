package io.github.alablan.stoneplus.file.io;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.elevated.SudoSessionFactory;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@link FileIo} 工厂 (V13.5) — 决定这次请求走普通 SFTP 还是 sudo 高权限通道.
 * <p>
 * 这是文件链路里"提权"唯一被允许发生的地方: Service 拿到的是 {@link FileIo}, 拿不到
 * {@link SudoSession}, 也就无法绕过判定去提权.
 *
 * <h2>两层兜底</h2>
 * <ol>
 *   <li>{@code FileController} 在解析 scope 后先挡一次 (NORMAL → 30_125) —— 用户看到的是
 *       干净的"无权限"文案, 而不是连上主机后才失败的半截结果</li>
 *   <li>{@link SudoSessionFactory} 再挡一次 —— 即使将来有别的调用方 (定时任务 /
 *       内部服务) 直接调 Service, 也拿不到提权通道</li>
 * </ol>
 * 判定口径都来自 {@link FileScope#sudoCapable()} (只读 account_type, 与 systemd 30_093 一致).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileIoFactory {

    private final RemoteFileTransportFactory transportFactory;
    private final SudoSessionFactory sudoSessionFactory;
    private final PathGuard pathGuard;
    private final StonePlusProperties properties;

    /**
     * 打开一条 {@link FileIo} (内部已建好 SSH 连接).
     *
     * @param elevated 是否走 sudo 高权限通道
     * @return 用完必须 {@code close()}
     */
    public FileIo open(FileScope scope, boolean elevated) {
        RemoteFileTransport transport = transportFactory.open(scope.identity());
        try {
            if (!elevated) {
                return new SftpFileIo(scope, transport, pathGuard, properties.getFile().getProbeTimeout());
            }
            return new SudoFileIo(scope, transport, sudoSessionFactory.open(scope, transport), pathGuard);
        } catch (RuntimeException e) {
            // 装配失败必须显式回收: 半开连接不会自动关闭, 并发开文件面板时迅速堆积
            // (RemoteFileTransportFactory 认证失败路径踩过同一个坑)
            transport.close();
            throw e;
        }
    }
}
