package io.github.alablan.stoneplus.host.dto.importtask;

import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;

import java.time.Instant;

/**
 * 账号导入任务 VO.
 * <p>
 * 用于 {@code POST /accounts/import} / {@code GET /accounts/import} 接口出参.
 * 导入任务只展示行处理状态与计数; 账号过期时间由账号快照和通用任务系统独立维护.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version}.
 *
 * @author Yanglf
 */
public record AccountImportTaskVO(
        String id,
        ImportTaskStatus status,
        Integer totalRows,
        Integer successCount,
        Integer overwriteCount,
        Integer failCount,
        String fileName,
        String operator,
        Instant createTime,
        Instant finishedAt
) {}
