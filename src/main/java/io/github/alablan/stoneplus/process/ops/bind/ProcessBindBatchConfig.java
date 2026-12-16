package io.github.alablan.stoneplus.process.ops.bind;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;

import java.util.List;

/**
 * 进程纳管批量绑定 (processBindBatch) op 配置 (2026-10-27).
 * <p>
 * 批量自动绑定: 对每个纳管用现有三组特征跑服务端匹配,
 * 三分结果 — 候选=1 绑定 (BIND_OK) / 候选=N 歧义 (BIND_AMBIGUOUS, 附候选数) /
 * 候选=0 未命中 (BIND_NO_MATCH). 无附加参数 (bind 无 force/observeSeconds/debug).
 *
 * @author Yanglf
 */
public class ProcessBindBatchConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 本批全部目标纳管 ID (提交侧已保序去重 + 状态门过滤) */
    private List<String> processIds;

    public List<String> getProcessIds() {
        return processIds;
    }

    public void setProcessIds(List<String> processIds) {
        this.processIds = processIds;
    }
}
