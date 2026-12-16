package io.github.alablan.stoneplus.process.ops.detailcollect;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * 进程扩展信息采集 (processDetailCollect) op 配置.
 * <p>
 * 与 {@link io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckConfig}
 * 同构 (批量 {@code processIds} 优先 / 单值 {@code processId} 兼容存量与单测):
 * <ul>
 *     <li><b>批量</b> (定时采集): {@link #processIds} 持目标纳管 ID 列表,
 *     一个 task 装 N 个 item.</li>
 *     <li><b>单值</b>: 兼容存量 config_json + 单测构造. 手动端点
 *     ({@code POST /process/{id}/collect-detail}) 是同步路径不走 task, 不经本 config.</li>
 * </ul>
 *
 * @author Yanglf
 */
public class ProcessDetailCollectConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 进程纳管 ID (旧单值字段, 兼容存量 config_json + 单测) */
    private String processId;

    /** 批量采集目标 ID 列表 (定时提交路径). 非空时优先于 {@link #processId}. */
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
