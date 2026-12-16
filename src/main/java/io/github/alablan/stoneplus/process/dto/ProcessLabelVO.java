package io.github.alablan.stoneplus.process.dto;

import java.time.Instant;

/**
 * 服务标签 VO.
 * <p>
 * 用于 {@code GET /process-label/{id}} / {@code POST /process-label} / {@code GET /process-label/list} 等接口出参.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version}.
 *
 * @author Yanglf
 */
public record ProcessLabelVO(
        String id,
        String labelName,
        String labelDesc,
        String color,
        Instant createTime,
        Instant updateTime
) {}
