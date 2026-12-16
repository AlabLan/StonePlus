package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;

import java.time.Instant;
import java.util.List;

/**
 * 进程纳管详情 / 列表 VO.
 * <p>
 * 用于 {@code GET /process/{id}} / {@code POST /process} / {@code PUT /process/{id}} /
 * {@code GET /process/page} 等接口出参. 与 {@code HostDetailVO} 同模式 — 不暴露
 * {@code createBy} / {@code updateBy} / {@code version} (BaseEntity 审计字段).
 *
 * <h2>{@code matchPatterns}</h2>
 * 反序列化自 entity 的 {@code matchPatternsJson} 字符串; 内部已用 {@code JsonUtils} 解析为 List.
 *
 * <h2>{@code labelIds}</h2>
 * 该服务已绑定的服务标签 id 列表 (1:n, 全量返回; 未绑 = 空列表).
 * 由 Service 层批量查询 process_label_relation 组装, 避免 N+1.
 *
 * <h2>{@code listeningPorts}</h2>
 * 反序列化自 entity 的 {@code listeningPortsJson} (JSON 数组); 三态: null = 未采集/未知
 * (ss 缺失 / 查询失败), 空列表 = 无监听端口, 非空 = 端口列表. 仅展示, 不参与判定.
 *
 * <h2>v1 业务态字段</h2>
 * v1 已落库但 v2 才消费的字段 ({@code processUser} / {@code processCwd} /
 * {@code processStartTime} / {@code pinnedCmdline} / {@code lastRestartAt} /
 * {@code lastRestartCount}) 一律对外暴露 — 前端详情页可展示, 用户也能直观看到"当前没绑 PID".
 *
 * @author Yanglf
 */
public record ProcessManagedVO(
        String id,
        String hostId,
        String accountId,
        String name,
        ProcessEntryMode entryMode,
        String deployPath,
        String execStart,
        String execStop,
        List<String> matchPatterns,
        /** 排除特征 (v2): 必须全部"不含"; 未配置 = 空列表 */
        List<String> excludePatterns,
        /** 工作目录特征 (v2, 单值, 前缀目录语义); 未配置 = null */
        String cwdPattern,
        ProcessBusinessState businessState,
        Integer mainPid,
        String processUser,
        String processCwd,
        Instant processStartTime,
        String pinnedCmdline,
        List<PortBinding> listeningPorts,
        Integer lastMatchCount,
        LastChangeCode lastChangeCode,
        String lastChangeMessage,
        Instant lastRestartAt,
        Integer lastRestartCount,
        /**
         * 当前运行进程是否以调试模式启动 (2026-09-10): null=非平台启动 / false=正常 / true=调试
         * (输出重定向到部署目录 .stoneplus-debug-start.log) — true 时前端展示 DEBUG 徽标 + banner.
         */
        Boolean debugRunning,
        /** 最近一次探活执行时刻 (拿到结论才刷新; null=从未探活) */
        Instant lastHealthCheckAt,
        List<String> labelIds,
        /**
         * 归属账号的用户名 (Controller 批量补齐, 防 N+1); 注意与 {@code processUser}
         * (OS 进程运行用户, 探活采集) 无关. 归属账号已删除时为 null (fail-soft),
         * 前端展示「未知账号」— 不再把 accountId 渲染成裸 id (2026-11-13 生产字典截断事故).
         */
        String username,
        /** 归属主机的 IP (Controller 批量补齐); 主机已删除时为 null (fail-soft) */
        String hostIp,
        Instant createTime,
        Instant updateTime
) {}