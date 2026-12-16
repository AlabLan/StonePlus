package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.time.Instant;
import java.util.List;

/**
 * 账号详情 VO (含 JOIN host 扩展字段).
 * <p>
 * 用于 {@code GET /accounts/{id}} / {@code POST /accounts} / {@code GET /accounts} 等接口出参.
 * <p>
 * <strong>不暴露 password 字段</strong> - 防止 AES 密文泄露, 改密走单独 {@code PUT /accounts/{id}/password}.
 * <p>
 * 新增 {@link #lastCheckCategory}, 透传自 {@code host_account.last_check_category}。
 * 语义: SUCCESS=null (无分类), FAILED=具体枚举。
 */
public record AccountDetailVO(
        String id,
        String hostId,
        String ip,
        /** JOIN host.hostname */
        String hostname,
        /** JOIN host.osType */
        String osType,
        /** JOIN host.status */
        HostStatus hostStatus,
        String username,
        AccountType accountType,
        Instant passwordExpireTime,
        Boolean passwordExpirePending,
        Instant lastCheckTime,
        CheckResult lastCheckResult,
        /** 最近一次 checkSsh 失败分类 (成功 = null); 来自 host_account.last_check_category */
        FailureCategory lastCheckCategory,
        /**
         * 最近一次「SSH账号过期时间查询」(getExpireTime) 的结果 (从 check_log 反查):
         * true=FAILED → 当前 {@code passwordExpireTime} 是上次成功查询的旧值, 主机实况未知;
         * false=最近一次查询成功; null=从未查询过. 三态语义对齐 {@code lastCheckResult}.
         */
        Boolean lastExpireQueryFailed,
        /** 最近一次过期时间查询的发生时间 (无论成败; 从未查询 = null) */
        Instant lastExpireQueryTime,
        /** 账号标签 id 列表 (来自 account_label_relation, 空 = 未打标签) */
        List<String> labelIds,
        Instant createTime,
        Instant updateTime
) {}