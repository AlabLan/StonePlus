package io.github.alablan.stoneplus.ssh.core;

import io.github.alablan.stoneplus.task.entity.Task;

import java.util.List;

/**
 * Op 自定义 item 落库 SPI.
 * <p>
 * Worker 执行完 Pipeline 后调用, 替代原来的通用 writeItems().
 * 每个 op 实现自己的 item 构造 + 批量插入逻辑.
 * <p>
 * 实现类放在 {@code host/ops/} 业务包, 框架层 ({@code ssh/core}) 仅定义接口.
 *
 * @param <C> 操作配置类型
 * @author Yanglf
 */
public interface TaskItemWriter<C extends SshOperationConfig> {

    /**
     * 将执行结果写入 op 专属 item 表.
     *
     * @param task     当前任务 (取 id / opName)
     * @param outcomes Pipeline 产出的所有结果 (含 timing + commandLog)
     * @param config   操作配置 (可从中取 accountIdByIdentityKey 等映射)
     */
    void write(Task task, List<TaskOutcome> outcomes, C config);
}
