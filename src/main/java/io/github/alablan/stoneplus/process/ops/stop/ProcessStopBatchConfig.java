package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import com.fasterxml.jackson.annotation.JsonAlias;

import java.util.List;

/**
 * 进程纳管批量停止 (processStopBatch) op 配置 (2026-10-27).
 * <p>
 * 与单条 {@link ProcessStopConfig} 同构, 差异仅在 processIds 是 List —
 * <strong>一个 task 装 N 个 item</strong> (模式 A); force/reviveWatchSeconds 是
 * <strong>批量级统一值</strong> (一次请求一个值作用于全量选中项, 逐条混选不存在).
 *
 * @author Yanglf
 */
public class ProcessStopBatchConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 本批全部目标纳管 ID (提交侧已保序去重 + 状态门过滤) */
    private List<String> processIds;

    /** 强制停止 (批量级统一布尔) — 直接 SIGKILL, 语义同单条 */
    private Boolean force;

    /**
     * 死后拉起观察窗秒数 (批量级统一值): null=缺省 20s / 0=不观察 / 1-120=自定义
     * (批量 UI 只发 0 或 20; 后端口径与单条 stop 一致).
     * <p>
     * {@code @JsonAlias("observeSeconds")}: 存量 task.configJson 兼容 (2026-11-27 改名).
     */
    @JsonAlias("observeSeconds")
    private Integer reviveWatchSeconds;

    public List<String> getProcessIds() {
        return processIds;
    }

    public void setProcessIds(List<String> processIds) {
        this.processIds = processIds;
    }

    public Boolean getForce() {
        return force;
    }

    public void setForce(Boolean force) {
        this.force = force;
    }

    public Integer getReviveWatchSeconds() {
        return reviveWatchSeconds;
    }

    public void setReviveWatchSeconds(Integer reviveWatchSeconds) {
        this.reviveWatchSeconds = reviveWatchSeconds;
    }
}
