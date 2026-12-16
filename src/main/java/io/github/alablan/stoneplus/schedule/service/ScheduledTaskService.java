package io.github.alablan.stoneplus.schedule.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskCreateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskUpdateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskVO;
import io.github.alablan.stoneplus.task.dto.TaskVO;

import java.util.List;

/**
 * 定时调度管理服务 (业务表 CRUD + Quartz 同步联动).
 * <p>
 * 业务表是唯一真相源: create → register, update → reschedule, delete → remove,
 * enable/disable → register/remove. 所有 Quartz 变更都通过 {@link ScheduleSyncService}.
 *
 * @author Yanglf
 */
public interface ScheduledTaskService {

    /**
     * 创建调度 (enabled=true, 立即注册到 Quartz).
     *
     * @param creator 创建者用户名 (Controller 从 SecurityContext 取, 兜底 system)
     */
    ScheduledTaskVO create(ScheduledTaskCreateRequest req, String creator);

    /** 更新调度 (cron/timezone 变更自动 reschedule; null 字段不改) */
    ScheduledTaskVO update(String id, ScheduledTaskUpdateRequest req);

    /** 详情 (含 Quartz 实时 next/last fire) */
    ScheduledTaskVO detail(String id);

    /** 分页 (name / opName / enabled 过滤) */
    PageResult<ScheduledTaskVO> list(PageQuery query, String name, String opName, Boolean enabled);

    /** 真删调度 (Quartz job 一并移除; 历史 task 保留, 无 FK) */
    void delete(String id);

    /** 启用: enabled=true + 注册 Quartz */
    ScheduledTaskVO enable(String id);

    /** 停用: enabled=false + 移除 Quartz job (残留绝不触发, Job 侧守卫兜底) */
    ScheduledTaskVO disable(String id);

    /** 立即触发一次 (调度需已注册; 触发语义由 ScheduleTriggerService 守卫) */
    void triggerNow(String id);

    /** 执行历史 (task 表按 scheduled_task_id 反查, 含空集 SKIPPED 行) */
    PageResult<TaskVO> listTasks(String id, PageQuery query);

    /** 可选操作列表 (registry.names()) */
    List<String> operationNames();
}
