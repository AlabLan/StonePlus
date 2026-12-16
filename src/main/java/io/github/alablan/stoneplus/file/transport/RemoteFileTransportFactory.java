package io.github.alablan.stoneplus.file.transport;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * {@link RemoteFileTransport} 工厂 — 建连 + 认证 + 打开 SFTP 子系统.
 * <p>
 * 复用共享 {@code SshClient} 单例 (config/SshClientConfig), 每个请求派生独立
 * ClientSession — 同 ShellSessionFactory 的连接模型.
 * <p>
 * <b>凭据处理</b>: 明文密码只在建连期间存在于局部变量 (栈上), 不写入任何实例字段、
 * 不做缓存 — 与 ShellSessionFactory 同一口径, 避免 heap dump 泄漏.
 * <p>
 * <b>认证失败必须显式关闭半开 session</b>: 处于半认证态的连接不会自动回收,
 * 并发打开文件面板时会迅速堆积 (WebShell 踩过的坑).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RemoteFileTransportFactory {

    private final SshClient sshClient;
    private final CredentialProvider credentialProvider;
    private final StonePlusProperties properties;

    /**
     * 打开一条已认证的 SFTP 传输通道.
     *
     * @param identity 目标主机账号
     * @return 用完必须 {@code close()} (try-with-resources)
     * @throws BusinessException HOST_CONNECT_FAILED / HOST_AUTH_FAILED — 三要素文案由上层按操作补齐
     */
    public RemoteFileTransport open(HostIdentity identity) {
        String password = credentialProvider.provide(identity);
        if (password == null) {
            throw new BusinessException(ResultCode.HOST_AUTH_FAILED,
                    "无法获取账号 " + identity.user() + "@" + identity.ip() + " 的密码");
        }
        Duration timeout = properties.getFile().getConnectTimeout();
        ClientSession session = null;
        try {
            session = sshClient.connect(identity.user(), identity.ip(), identity.port())
                    .verify(timeout)
                    .getSession();
        } catch (Exception e) {
            quietlyClose(session);
            // 必须留根因: connect 阶段的失败被翻成 30100 后, 原始异常 (KEX 协商 /
            // 超时 / 连接重置…) 全部丢失, 用户侧只剩一句"SSH 连接失败"无从排查
            log.warn("[file] SSH 连接失败: {}@{}:{} — {}",
                    identity.user(), identity.ip(), identity.port(), e.toString());
            throw new BusinessException(ResultCode.HOST_CONNECT_FAILED,
                    "SSH 连接失败: " + identity.user() + "@" + identity.ip() + ":" + identity.port());
        }
        try {
            session.addPasswordIdentity(password);
            // verify 只保证"在超时前返回结果", 不保证认证成功 — 必须自己判 isSuccess
            if (!session.auth().verify(timeout).isSuccess()) {
                quietlyClose(session);
                throw new BusinessException(ResultCode.HOST_AUTH_FAILED,
                        "SSH 认证失败: " + identity.user() + "@" + identity.ip());
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            quietlyClose(session);
            log.warn("[file] SSH 认证异常: {}@{} — {}",
                    identity.user(), identity.ip(), e.toString());
            throw new BusinessException(ResultCode.HOST_AUTH_FAILED,
                    "SSH 认证失败: " + identity.user() + "@" + identity.ip());
        }
        try {
            SftpClient sftp = SftpClientFactory.instance().createSftpClient(session);
            return new RemoteFileTransport(session, sftp, identity.user());
        } catch (Exception e) {
            quietlyClose(session);
            // 明确报"不支持 SFTP 子系统", 不能表现为"空目录" (SPEC §12 风险 2)
            throw new BusinessException(ResultCode.FILE_OP_UNSUPPORTED,
                    "远端主机 " + identity.ip() + " 不支持 SFTP 子系统, 文件管理不可用");
        }
    }

    private void quietlyClose(ClientSession session) {
        try {
            if (session != null && session.isOpen()) {
                session.close(false);
            }
        } catch (Exception e) {
            log.debug("[file] 关闭半开 session 异常 (忽略): {}", e.toString());
        }
    }
}
