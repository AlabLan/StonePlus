package io.github.alablan.stoneplus.systemd.ops.restart;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

/**
 * systemd 服务纳管 restart op 配置.
 * <p>
 * 字段最小化: 只需 serviceId (其余 hostId/accountId/unitName 都从 systemd_service
 * 表加载, 不走 config).
 *
 * @author Yanglf
 */
public class SystemdRestartConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** systemd 服务纳管 ID (业务标识, 用于反查 systemd_service) */
    private String serviceId;

    public String getServiceId() {
        return serviceId;
    }

    public void setServiceId(String serviceId) {
        this.serviceId = serviceId;
    }
}
