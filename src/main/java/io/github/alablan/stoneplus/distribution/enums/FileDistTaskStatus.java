package io.github.alablan.stoneplus.distribution.enums;

/**
 * 文件分发任务状态 (SPEC_FILE_DISTRIBUTION §0.10 / §1.3).
 * <p>
 * 与通用 task 系统的状态集刻意不同: 多一个 DRAFT (草稿即记录, 上传解析后即落库),
 * 少 PENDING 语义复用 (此处的 PENDING 是"已提交待 worker 认领"的调度交接区状态,
 * 正常生命周期 &lt; 1s).
 *
 * @author Yanglf
 */
public enum FileDistTaskStatus {
    DRAFT,
    PENDING,
    RUNNING,
    SUCCESS,
    PARTIAL,
    FAILED,
    CANCELLED;

    /** 是否终态 (终态任务不可取消 / 不可覆盖重传, 仅可删除) */
    public boolean isTerminal() {
        return this == SUCCESS || this == PARTIAL || this == FAILED || this == CANCELLED;
    }
}
