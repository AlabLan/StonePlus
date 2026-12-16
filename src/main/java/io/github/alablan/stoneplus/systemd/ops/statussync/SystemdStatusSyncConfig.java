package io.github.alablan.stoneplus.systemd.ops.statussync;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * systemd 服务纳管状态同步 op 配置.
 * <p>
 * 支持两种模式:
 * <ul>
 *     <li><b>批量</b> (定时探活, 2026-09-08 改造): {@link #serviceIds} 持目标纳管 ID 列表,
 *         一个 task 装 N 个 item, 每纳管一条 outcome 一条 item.</li>
 *     <li><b>单值</b> (兼容存量): {@link #serviceId} 单值. 仅供旧 config_json 反序列化
 *         与单测构造路径使用 — 手动探活端点 ({@code POST /systemd/{id}/status-sync})
 *         是同步路径不走 task, 不经本 config.</li>
 * </ul>
 * <p>
 * 与启停不同: 探测永远无 sudo, NORMAL 账号也可执行.
 *
 * @author Yanglf
 */
public class SystemdStatusSyncConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** systemd 服务纳管 ID (业务标识, 用于反查 systemd_service). 旧单值字段, 兼容存量 config_json. */
    private String serviceId;

    /** 批量探活目标 ID 列表 (定时提交路径). 非空时优先于 {@link #serviceId}. */
    private List<String> serviceIds;

    public String getServiceId() {
        return serviceId;
    }

    public void setServiceId(String serviceId) {
        this.serviceId = serviceId;
    }

    public List<String> getServiceIds() {
        return serviceIds;
    }

    public void setServiceIds(List<String> serviceIds) {
        this.serviceIds = serviceIds;
    }
}

