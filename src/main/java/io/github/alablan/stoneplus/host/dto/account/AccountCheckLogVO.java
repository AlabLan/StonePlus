package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.time.Instant;

/**
 * 账号操作历史 VO.
 * <p>
 * 用于 {@code GET /accounts/{id}/history} 接口出参.
 * <p>
 * <strong>不暴露 accountId</strong> - 已经在 path 上, 重复暴露无意义.
 * <strong>不暴露 createBy/updateBy/version</strong> - 运维审计字段, 前端无需关心.
 * <p>
 * 新增 {@link #category} 字段, 透传自 {@code host_account_check_log.category}。
 * 语义: SUCCESS=null (无分类), FAILED=具体枚举 (例 AUTH_FAIL / CONNECT_TIMEOUT)。
 */
public record AccountCheckLogVO(
        String id,
        CheckType checkType,
        Instant checkTime,
        CheckResult result,
        /** 失败分类 (成功 = null, 失败 = 枚举名); 来自 host_account_check_log.category */
        FailureCategory category,
        String message,
        /** 仅 EXPIRE_QUERY 填充 */
        Instant expireTime,
        Instant createTime
) {}