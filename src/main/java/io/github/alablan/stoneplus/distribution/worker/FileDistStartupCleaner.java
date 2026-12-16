package io.github.alablan.stoneplus.distribution.worker;

import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 文件分发崩溃恢复 (SPEC_FILE_DISTRIBUTION §1.3) — 启动时孤儿状态重置.
 * <p>
 * 行状态在 DB 里是独立两表结构白赚的能力: 重启时 RUNNING 任务回 PENDING
 * (执行意图已持久化, worker 照常认领), RUNNING 行回 PENDING — 已
 * SUCCESS/SKIPPED/FAILED 的行不重跑, <b>天然行级续跑</b>. 传输临时文件残留
 * 靠流式写 create/truncate 语义自愈 (重跑直接覆盖), 无需专门清理.
 * <p>
 * 先例行: {@code TerminalSessionStartupCleaner}. 顺序: 先重置行再重置任务 —
 * worker 认领后 harness 只喂 PENDING 行, 先保证行集就绪.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileDistStartupCleaner implements ApplicationRunner {

    private final FileDistTaskMapper taskMapper;
    private final FileDistItemMapper itemMapper;

    @Override
    public void run(ApplicationArguments args) {
        int rows = itemMapper.resetRunningRows();
        int tasks = taskMapper.resetRunningTasks();
        if (tasks > 0 || rows > 0) {
            log.info("[file-dist] 崩溃恢复完成: {} 个任务回 PENDING, {} 行回 PENDING (已终态行不重跑)", tasks, rows);
        }
    }
}
