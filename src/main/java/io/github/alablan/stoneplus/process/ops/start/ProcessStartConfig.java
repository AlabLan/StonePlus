package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

/**
 * 进程纳管 start op 配置.
 * <p>
 * 字段最小化: 只需 processId (其余 hostId/accountId/deployPath/execStart/matchPatterns
 * 都从 process_managed 表加载, 不走 config).
 *
 * @author Yanglf
 */
public class ProcessStartConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 进程纳管 ID (业务标识, 用于反查 process_managed) */
    private String processId;

    /**
     * 调试启动模式 (2026-09-10) — true 时业务进程 stdout/stderr 重定向到部署目录
     * {@code .stoneplus-debug-start.log} (覆盖写), 供启动失败排障; 默认 false 正常模式.
     * 随 configJson 落 task 表, 启动方式可审计.
     */
    private boolean debug;

    public String getProcessId() {
        return processId;
    }

    public void setProcessId(String processId) {
        this.processId = processId;
    }

    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }
}