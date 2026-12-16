package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@link SudoSession} 的唯一构造点 (V13.5).
 * <p>
 * 收在一处的原因: "能不能提权" 与 "SUDO_PASS 的密码从哪来" 是<b>安全判定</b>,
 * 散在多个调用方 (文件读写 / 列目录) 就必然会有一处漏判 —— 而漏判的后果是
 * 以 root 身份动别人的生产文件.
 *
 * <h2>判定口径</h2>
 * 只读 {@code host_account.account_type} (经 {@link FileScope#sudoCapable()}),
 * 与 systemd 模块的 {@code SYSTEMD_ACCOUNT_NO_PRIVILEGE}(30_093) 完全一致, 不做运行时探测:
 * 类型登记错了 / 权限被撤销时由真实 sudo 报错兜底, 且那时错误文案是准的
 * (见 {@link SudoSession#assertSudoOk}).
 *
 * <h2>明文密码</h2>
 * 仅 SUDO_PASS 需要 (sudo 校验的是登录者自己的密码), 每次请求现取现用,
 * 不缓存 —— 与 {@code RemoteFileTransportFactory} / {@code HostCredentialProvider} 同一口径.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SudoSessionFactory {

    private final CredentialProvider credentialProvider;
    private final StonePlusProperties properties;

    /**
     * 建一条提权会话.
     *
     * @param transport 已认证的通道 (SFTP + exec 共用同一条 SSH 连接)
     * @throws BusinessException FILE_NO_SUDO_PRIVILEGE(30_125) 账号类型为 NORMAL (或为空)
     * @throws BusinessException FILE_SUDO_AUTH_FAILED(30_126) 需要密码却取不到
     */
    public SudoSession open(FileScope scope, RemoteFileTransport transport) {
        if (!scope.sudoCapable()) {
            throw new BusinessException(ResultCode.FILE_NO_SUDO_PRIVILEGE,
                    "账号类型为 NORMAL, 不可使用高权限文件操作 (请在 SSH 账号清单中核对账号类型)");
        }
        String password = null;
        if (SudoCommands.needsPasswordOnStdin(scope.accountType())) {
            password = credentialProvider.provide(scope.identity());
            if (password == null || password.isBlank()) {
                throw new BusinessException(ResultCode.FILE_SUDO_AUTH_FAILED,
                        "无法获取账号 " + scope.identity().user() + " 的密码用于 sudo 认证");
            }
        }
        log.debug("[file] 打开高权限通道: {}@{} (类型 {})", scope.identity().user(),
                scope.identity().ip(), scope.accountType());
        return SudoSession.of(transport, scope.accountType(), password,
                properties.getFile().getElevatedTimeout());
    }
}
