package io.github.alablan.stoneplus.host.dto.accountlabel;

import java.time.Instant;

/**
 * 账号标签 VO.
 * <p>
 * 用于 {@code GET /account-label/{id}} / {@code POST /account-label} / {@code GET /account-label/list} 等接口出参.
 * <p>
 * <strong>不暴露</strong> {@code createBy} / {@code updateBy} / {@code version}.
 *
 * @author Yanglf
 */
public record AccountLabelVO(
        String id,
        String labelName,
        String labelDesc,
        String color,
        Instant createTime,
        Instant updateTime
) {}
