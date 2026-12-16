package io.github.alablan.stoneplus.schedule.config;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.schedule.service.ScheduleSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动时同步业务表 → Quartz (业务表是唯一真相源, 启动全量重建).
 * <p>
 * {@code stone-plus.task.schedule.enabled=false} (测试 profile) 时只清 group 不注册,
 * 避免 Spring TestContext 缓存下多个 context 的 Runner 互相干扰.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleBootstrapRunner implements ApplicationRunner {

    private final ScheduleSyncService syncService;
    private final StonePlusProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (properties.getTask().getSchedule().isEnabled()) {
            log.info("[schedule] 启动重建: 按业务表全量注册 Quartz job");
            syncService.reconcileAll();
        } else {
            log.info("[schedule] 调度未启用 (stone-plus.task.schedule.enabled=false), 清空 Quartz group");
            syncService.clearGroup();
        }
    }
}
