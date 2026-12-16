package io.github.alablan.stoneplus.process.ops.restart;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

/**
 * 进程纳管 restart op 配置.
 *
 * @author Yanglf
 */
public class ProcessRestartConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    private String processId;

    /**
     * start 阶段调试启动模式 (2026-09-10, 与 {@code ProcessStartConfig.debug} 同语义) —
     * true 时重启后的新进程 stdout/stderr 重定向到部署目录 {@code .stoneplus-debug-start.log}.
     * 调试期间改配置重启验证可保持 true 继续采集输出; 排障完成后以 debug=false 重启恢复正常.
     */
    private boolean debug;

    /**
     * 强制重启 (2026-10-26) — true 时停止阶段直接 KILL (跳过 TERM 与宽限轮询),
     * 启动阶段不变. 默认 false 优雅. 随 configJson 落 task 表可审计.
     */
    private boolean force;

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

    public boolean isForce() {
        return force;
    }

    public void setForce(boolean force) {
        this.force = force;
    }
}