package io.github.alablan.stoneplus.host.dto.host;

import java.time.Instant;

/**
 * 主机标签 VO.
 * <p>
 * 用于 {@code GET /host-label/{id}} / {@code POST /host-label} / {@code GET /host-label/list} 等接口出参.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version}.
 *
 * @author Yanglf
 */
public record HostLabelVO(
        String id,
        String labelName,
        String labelDesc,
        String color,
        Instant createTime,
        Instant updateTime
) {}
