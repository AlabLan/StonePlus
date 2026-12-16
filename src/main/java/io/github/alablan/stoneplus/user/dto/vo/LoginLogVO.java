package io.github.alablan.stoneplus.user.dto.vo;

import io.github.alablan.stoneplus.user.entity.LoginFailureReason;

import java.time.Instant;

/**
 * 登录审计视图 (SPEC §4.3 GET /admin/login-logs).
 * <p>
 * 包含成功 / 失败两种状态; {@code failureReason} 仅 success=false 时填.
 *
 * @author Yanglf
 */
public record LoginLogVO(
        String id,
        String userId,
        String username,
        Boolean success,
        LoginFailureReason failureReason,
        String ip,
        String device,
        String browser,
        String os,
        Instant loginAt
) {
}