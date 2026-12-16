package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 进程纳管 stop op 配置.
 *
 * @author Yanglf
 */
public class ProcessStopConfig extends SshOperationConfig {

    private static final long serialVersionUID = 1L;

    /** 进程纳管 ID (业务标识) */
    private String processId;

    /** 强制停止 (跳过 SIGTERM 优雅期, 直接 SIGKILL) */
    private Boolean force;

    /**
     * 死后拉起观察窗秒数 (停止选项, 2026-09-04 提案落地; 2026-11-27 由
     * observeSeconds 改名 — 观察对象是"停止后进程被拉起", 守护拉起只是原因之一,
     * 手工重启/crontab 同样命中, 名字对齐语义):
     * <ul>
     *     <li>{@code null} (缺省) → 20s — 向后兼容: 老 configJson / API 不带参数, 行为与历史一致</li>
     *     <li>{@code 0} → 不观察: 进程死亡 (PID 消失或成僵尸) 即判定停止成功, 任务立即结束;
     *     注意 ≠ 零验证 — 首轮 probe 必跑 (do-while), 立即拉起仍会被 matchBranch 当场发现</li>
     *     <li>{@code 1 ~ 120} → 自定义观察窗秒数 (本期 UI 只暴露 0/20 两档, 参数层留口子)</li>
     * </ul>
     * Controller 入口校验 0-120 (30_085)。
     * <p>
     * {@code @JsonAlias("observeSeconds")}: 存量 task.configJson 反序列化兼容 —
     * 历史任务 JSON key 是 observeSeconds, 不加 alias 会被 Jackson 静默丢参
     * (默认忽略未知字段), 老任务重放时观察窗设置失效.
     */
    @JsonAlias("observeSeconds")
    private Integer reviveWatchSeconds;

    public String getProcessId() {
        return processId;
    }

    public void setProcessId(String processId) {
        this.processId = processId;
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
