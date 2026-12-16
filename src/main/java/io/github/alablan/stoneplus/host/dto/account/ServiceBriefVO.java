package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;

/**
 * 服务引用账号页 - 引用方服务摘要（展开行下钻用）.
 * <p>
 * 见 {@code docs/SPEC_SERVICE_REFERENCED_ACCOUNTS.md §3.2}。归属信息（username / hostIp）
 * 由 Service 层批量 fail-soft 补齐（防 N+1），口径对齐 {@code ProcessManagedVO}:
 * <ul>
 *     <li>账号已删 → {@code username=null}, {@code accountDeleted=true}（前端展示「未知账号」）</li>
 *     <li>主机已删 → {@code hostIp=null}（前端兜底 '-'）</li>
 * </ul>
 *
 * @author Yanglf
 */
public record ServiceBriefVO(
        /** process_managed.id → 跳 /process/detail/:id */
        String id,
        String name,
        ProcessBusinessState businessState,
        /** 主机已删 = null，前端兜底 '-' */
        String hostIp,
        /** 账号已删 = null，前端展示「未知账号」 */
        String username,
        /** username == null */
        boolean accountDeleted
) {}
