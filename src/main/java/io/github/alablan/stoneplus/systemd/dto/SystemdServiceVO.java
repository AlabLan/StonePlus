package io.github.alablan.stoneplus.systemd.dto;

import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;

import java.time.Instant;
import java.util.List;

/**
 * systemd 服务纳管 VO (列表 / 详情共用).
 * <p>
 * 快照字段 (loadState / unitFileState / subState / mainPid / description) 原值透传,
 * 由前端按 {@code SystemdServiceState} + LoadState 组合渲染 (如 not-found 警告条).
 *
 * <h2>前端可用 {@code serviceState} 直接决定操作可用性</h2>
 * {@link SystemdServiceState#actionable()} 的语义已同步给前端:
 * UNKNOWN / UNTRACKED 只可探活, 其余四态可启停重启.
 *
 * @author Yanglf
 */
public record SystemdServiceVO(
        String id,
        String hostId,
        String accountId,
        String unitName,
        /** 纳管入口 — 前端据此给 TO_INSTALL 服务展示"装好后再来探活"的引导 */
        SystemdEntryMode entryMode,
        String description,
        SystemdServiceState serviceState,
        String loadState,
        String unitFileState,
        String subState,
        Integer mainPid,
        String lastChangeCode,
        String lastChangeMessage,
        Instant lastSyncAt,
        /**
         * 最近一次同步是否成功 ({@code null} = 从未同步过, {@code false} = 同步失败).
         * <p>
         * 与 {@code serviceState} 正交: 失败时业务态保持原值等自愈, 前端应据此
         * 展示"状态可能已过期"的告警条, 避免用户把过期状态当成当前真相.
         */
        Boolean lastSyncSuccess,
        /** 最近一次同步失败原因 (SSH 连不上 / 非 systemd 主机 / systemctl 报错) */
        String lastSyncError,
        List<String> labelIds,
        /**
         * 归属账号的用户名 (Controller 批量补齐, 防 N+1). 归属账号已删除时为 null
         * (fail-soft), 前端展示「未知账号」— 不把 accountId 渲染成裸 id (2026-11-13 字典截断事故).
         */
        String username,
        /** 归属主机的 IP (Controller 批量补齐); 主机已删除时为 null (fail-soft) */
        String hostIp,
        Instant createTime,
        Instant updateTime
) {}
