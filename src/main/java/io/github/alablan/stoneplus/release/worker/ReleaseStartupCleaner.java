package io.github.alablan.stoneplus.release.worker;

import io.github.alablan.stoneplus.release.mapper.ReleaseBatchMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 发版崩溃恢复 (SPEC_RELEASE_ROLLBACK_V2 §5.2, ApplicationRunner) — 启动时孤儿状态重置.
 * <p>
 * v2 两段复位 (无 Worker): <b>行 → 批 → 单</b> 顺序有依赖不可调换.
 * 行级续跑: RUNNING/DISTRIBUTED 行回 PENDING, 已终态行不重跑; 重启段复位行
 * (RESTARTING → DISTRIBUTED) 由协调者的补分发步统一重建 tmp (已过 REPLACE 的行
 * tmp 被 mv 消费, 不重传必二次失败 — 2026-11-25 dev 实证), 幂等红线保证不产生
 * 重复落位 (tmp 指纹短路传输、备份根同名条目跳过).
 * 单级按段复位: DISTRIBUTING 回 DRAFT (重新分发), RESTARTING 回 DISTRIBUTED
 * (等人工重按「开始重启」— 与 v2 手动触发语义一致, 不再自动接续).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReleaseStartupCleaner implements ApplicationRunner {

    private final ReleaseTaskMapper taskMapper;
    private final ReleaseBatchMapper batchMapper;
    private final ReleaseItemMapper itemMapper;

    @Override
    public void run(ApplicationArguments args) {
        // 顺序红线: 行 (先) → 批 (次) → 单 (后)
        int rows = itemMapper.resetRunningRows() + itemMapper.resetDistributedRows();
        int batches = batchMapper.resetRunningBatches();
        int distributing = taskMapper.resetDistributingTasks();
        int restarting = taskMapper.resetRestartingTasks();
        if (rows > 0 || batches > 0 || distributing > 0 || restarting > 0) {
            log.info("[release] 崩溃恢复完成: {} 行回 PENDING, {} 批回 PENDING, {} 单回 DRAFT (重新分发), {} 单回 DISTRIBUTED (等人工重启)",
                    rows, batches, distributing, restarting);
        }
    }
}
