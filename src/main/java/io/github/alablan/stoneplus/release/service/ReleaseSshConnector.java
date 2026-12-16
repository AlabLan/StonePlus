package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import org.springframework.stereotype.Component;

/**
 * 发版行 ssh 通道建连 seam (Pipeline.runSingleAttempt 同款包装: JschSshConnection +
 * LoggingSshConnection 命令审计) — 独立成组件的动机是测试红线「SSH 测试一律 mock
 * SshConnection, 禁连真机」: 行执行器注入本组件, 测试 mock 之; 生产实现一任务一连接、
 * 完即关 (不维护连接池红线不因 seam 改变).
 *
 * @author Yanglf
 */
@Component
public class ReleaseSshConnector {

    private final CredentialProvider credentialProvider;

    public ReleaseSshConnector(CredentialProvider credentialProvider) {
        this.credentialProvider = credentialProvider;
    }

    /**
     * 建立带命令审计的 SSH 连接 (启停探活通道), 调用方用完 close.
     *
     * @throws ReleaseRowSignals.RowFail TARGET_AUTH (凭据缺失/认证失败) / TARGET_CONNECT (连接失败)
     */
    public LoggingSshConnection connect(HostIdentity identity) {
        String password = credentialProvider.provide(identity);
        if (password == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP, ReleaseErrorCategory.TARGET_AUTH,
                    "无法获取账号 " + identity.user() + "@" + identity.ip() + " 的密码");
        }
        try {
            return new LoggingSshConnection(new JschSshConnection(identity, password));
        } catch (BusinessException e) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP, ReleaseErrorCategory.TARGET_AUTH,
                    "目标账号 " + identity.user() + "@" + identity.ip() + " 认证失败, 请检查账号密码");
        } catch (Exception e) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP, ReleaseErrorCategory.TARGET_CONNECT,
                    "目标主机 " + identity.ip() + " 连接失败: " + ReleaseRowSupport.rootMessageOf(e));
        }
    }
}
