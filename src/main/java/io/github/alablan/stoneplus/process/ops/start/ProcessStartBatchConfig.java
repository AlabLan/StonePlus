package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * 进程纳管批量启动 (processStartBatch) op 配置 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessStartConfig} 同构, 差异仅在 processIds 是 List —
 * <strong>一个 task 装 N 个 item</strong> (模式 A, 对齐探活批量化先例),
 * Resolver 批量解析产出 N 个 ResolvedTarget, 每 item 一条独立 SSH 连接.
 *
 * @author Yanglf
 */
public class ProcessStartBatchConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 本批全部目标纳管 ID (提交侧已保序去重 + 状态门过滤) */
    private List<String> processIds;

    /**
     * 调试启动模式 (批量级统一布尔) — 语义同 {@link ProcessStartConfig#isDebug}:
     * true 时业务进程 stdout/stderr 重定向到部署目录 {@code .stoneplus-debug-start.log}.
     */
    private boolean debug;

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
}
