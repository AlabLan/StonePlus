package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * 进程纳管批量重启 (processRestartBatch) op 配置 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessRestartConfig} 同构, 差异仅在 processIds 是 List —
 * <strong>一个 task 装 N 个 item</strong> (模式 A); force/debug 为批量级统一值.
 *
 * @author Yanglf
 */
public class ProcessRestartBatchConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 本批全部目标纳管 ID (提交侧已保序去重 + 状态门过滤) */
    private List<String> processIds;

    /** start 阶段调试启动 (批量级统一布尔), 语义同单条 */
    private boolean debug;

    /** 强制重启 (批量级统一布尔) — stop 阶段直接 KILL, 语义同单条 */
    private boolean force;

    public List<String> getProcessIds() {
        return processIds;
    }

    public void setProcessIds(List<String> processIds) {
        this.processIds = processIds;
    }

    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public boolean isForce() {
        return force;
    }

    public void setForce(boolean force) {
        this.force = force;
    }
}
