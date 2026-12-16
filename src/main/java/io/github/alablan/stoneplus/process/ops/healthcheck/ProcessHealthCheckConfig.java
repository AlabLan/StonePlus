package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * 进程纳管探活 (processHealthCheck) op 配置.
 * <p>
 * 支持两种模式:
 * <ul>
 *     <li><b>批量</b> (定时探活, 2026-09-08 改造): {@link #processIds} 持目标纳管 ID 列表,
 *         一个 task 装 N 个 item.</li>
 *     <li><b>单值</b> (兼容存量 + 单测): {@link #processId} 单值. 手动探活端点
 *         ({@code POST /process/{id}/health-check}) 是同步路径不走 task, 不经本 config.</li>
 * </ul>
 * <p>
 * 与 start / stop / restart 不同: 后三者为变更类操作, 保持单纳管单 task
 * (单条重试/取消语义); 探活只读幂等, 整批重试无成本, 适合批量.
 *
 * @author Yanglf
 */
public class ProcessHealthCheckConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 进程纳管 ID (业务标识, 用于反查 process_managed). 旧单值字段, 兼容存量 config_json. */
    private String processId;

    /** 批量探活目标 ID 列表 (定时提交路径). 非空时优先于 {@link #processId}. */
    private List<String> processIds;

    public String getProcessId() {
        return processId;
    }

    public void setProcessId(String processId) {
        this.processId = processId;
    }

    public List<String> getProcessIds() {
        return processIds;
    }

    public void setProcessIds(List<String> processIds) {
        this.processIds = processIds;
    }
}

