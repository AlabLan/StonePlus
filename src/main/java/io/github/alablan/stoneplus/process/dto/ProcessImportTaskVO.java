package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;

import java.time.Instant;

/**
 * 服务导入任务 VO.
 * <p>
 * 用于 {@code POST /process/import} / {@code GET /process/import} 接口出参.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version}.
 *
 * @author Yanglf
 */
public record ProcessImportTaskVO(
        String id,
        ImportTaskStatus status,
        Integer totalRows,
        Integer successCount,
        Integer skipCount,
        Integer failCount,
        Boolean autoMatch,
        String fileName,
        String operator,
        Instant createTime,
        Instant finishedAt
) {}
