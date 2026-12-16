package io.github.alablan.stoneplus.restart.worker;

import io.github.alablan.stoneplus.restart.mapper.RestartBatchMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartItemMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 重启域崩溃恢复 (SPEC_RESTART §6, ApplicationRunner) — 启动时孤儿状态重置,
 * 顺序红线「行 → 批 → 单」与 {@code ReleaseStartupCleaner} 一致.
 * <p>
 * 单段复位: RUNNING 行回 PENDING, RUNNING 批回 PENDING, RUNNING 单回 DRAFT
 * (等人工重按「开始重启」— 与发版手动触发语义一致). 行级续跑靠状态门自愈:
 * 已 STOPPED 的实例 STOP 步 no-op 直达 START; 已 ACTIVE 的实例 START 步
 * no-op 直达 VERIFY.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RestartStartupCleaner implements ApplicationRunner {

    private final RestartTaskMapper taskMapper;
    private final RestartBatchMapper batchMapper;
    private final RestartItemMapper itemMapper;

    @Override
    public void run(ApplicationArguments args) {
        // 顺序红线: 行 (先) → 批 (次) → 单 (后)
        int rows = itemMapper.resetRunningRows();
        int batches = batchMapper.resetRunningBatches();
        int tasks = taskMapper.resetRunningTasks();
        if (rows > 0 || batches > 0 || tasks > 0) {
            log.info("[restart] 崩溃恢复完成: {} 行回 PENDING, {} 批回 PENDING, {} 单回 DRAFT (等人工重按开始重启)",
                    rows, batches, tasks);
        }
    }
}
