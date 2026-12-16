package io.github.alablan.stoneplus.host.dto.account;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * 账号密码延期历史出参 VO.
 * <p>
 * 用于 {@code GET /accounts/{id}/reset-expiry-history} 接口.
 * <p>
 * 字段语义对齐 {@code host_entity.ResetExpiryLog}:
 * <ul>
 *     <li>{@code before_expire_time} + {@code before_never_expire} 表达延期前状态</li>
 *     <li>{@code after_expire_time} + {@code after_never_expire} 表达延期后状态
 *         (resetExpiry 任务成功后在<em>同一连接</em>内回查 {@code chage -l} 得到,
 *         由 ResultHandler 随记录落库; 回查失败时为 NULL/false)</li>
 * </ul>
 * <strong>never 标记不变量</strong>:
 * <ul>
 *     <li>{@code before_never_expire=true} ⇒ {@code before_expire_time} 必须为 null</li>
 *     <li>{@code after_never_expire=true} ⇒ {@code after_expire_time} 必须为 null</li>
 * </ul>
 *
 * @author Yanglf
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResetExpiryLogVO(
        String id,
        Instant createTime,
        String accountId,
        String executorAccountId,
        String result,
        String category,
        String strategy,
        String message,
        Instant beforeExpireTime,
        Boolean beforeNeverExpire,
        Instant afterExpireTime,
        Boolean afterNeverExpire
) {}