package io.github.alablan.stoneplus.host.dto.account;

import java.util.List;

/**
 * 服务引用账号页 - 单行 VO（账号主体 + 其引用服务聚合）.
 * <p>
 * 见 {@code docs/SPEC_SERVICE_REFERENCED_ACCOUNTS.md §3.2}。
 * <strong>嵌套 {@link AccountDetailVO} 而非复制状态字段</strong>: 状态信号
 * （lastCheckResult / lastCheckCategory / passwordExpireTime / passwordExpirePending /
 * lastExpireQueryFailed / lastExpireQueryTime / lastCheckTime 等）完整复用，与
 * {@code /accounts}、{@code /accounts/expiring} 同口径（D7），前端风险等级计算读
 * {@code row.account.*}，与临期页判定函数完全同源。
 *
 * @author Yanglf
 */
public record ServiceReferencedAccountVO(
        AccountDetailVO account,
        /** 活跃引用数: businessState ∈ {ACTIVE, READY} */
        int activeServiceCount,
        /** 全部引用数（含 DRAFT / STOPPED / FAILED / UNTRACKED） */
        int totalServiceCount,
        /** 展开行下钻用，按 businessState 活跃优先排序 */
        List<ServiceBriefVO> services,
        /** 账号已删除、仍挂着的服务（页头 alert 用，见 SPEC §3.5） */
        List<ServiceBriefVO> orphanServices
) {}
