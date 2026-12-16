package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一次性下载票据 (SPEC_FILE_MANAGEMENT §4.2.2).
 * <p>
 * 原生 {@code <a download>} 触发的是浏览器顶层导航, 无法携带 Authorization header —
 * 解法是一次性票据, <b>不是</b>把 bearer token 拼到 URL 上 (token 会落进浏览器历史与
 * Referer 且长期有效; 票据 60 秒 + 单次使用, URL 被分享出去也无法二次下载).
 * <p>
 * 存储: 内存 Map + TTL (单实例假设, 与 ShellSessionManager 同口径);
 * 签发前 PathGuard 已跑完, 载荷是<b>服务端校验过的值</b> — 下载时 URL 上的业务参数一律不信任.
 * 票据本身是认证凭据, 生成用 {@code SecureRandom} (与 TokenGenerator 同强度).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileDownloadTicketService {

    private static final int TICKET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StonePlusProperties properties;

    /** ticket → 载荷; 单次使用 (claim 即删) + TTL 双重兜底 */
    private final Map<String, DownloadClaim> tickets = new ConcurrentHashMap<>();

    /**
     * 下载票据载荷 — 服务端签发时的快照.
     *
     * @param ticket    票据字符串
     * @param userId    签发时刻的操作者 (审计/权限快照)
     * @param username  操作者名
     * @param scope     已解析的入口作用域 (root/allowEscape/identity 均为服务端值)
     * @param path      已过 PathGuard 的 canonical 路径
     * @param filename  下载展示文件名
     * @param size      签发时刻的文件大小 (下载时以远端实时 stat 为准)
     * @param createdAt 签发时刻
     */
    public record DownloadClaim(
            String ticket, String userId, String username,
            FileScope scope, String path, String filename, long size, Instant createdAt) {
    }

    /**
     * 签发票据 — 调用前必须已完成 PathGuard + stat.
     *
     * @param scope    已解析作用域
     * @param path     canonical 路径
     * @param filename 下载展示文件名
     * @param size     文件大小
     * @param user     签发者
     * @return 载荷 (含票据字符串)
     */
    public DownloadClaim issue(FileScope scope, String path, String filename, long size, CurrentUser user) {
        String ticket = newTicket();
        DownloadClaim claim = new DownloadClaim(ticket, user.userId(), user.username(),
                scope, path, filename, size, Instant.now());
        tickets.put(ticket, claim);
        return claim;
    }

    /**
     * 只读校验 (不消费) — AuthFilter 票据分支用: 只回答"票据当前是否有效",
     * 消费动作由下载 Controller 的 {@link #claim} 完成 (两次调用之间票据保持有效,
     * 并发重复下载时先 claim 者赢, 后者拿到 null 走 401).
     */
    public CurrentUser peekAsUser(String ticket) {
        DownloadClaim claim = tickets.get(ticket);
        if (claim == null || expired(claim)) {
            return null;
        }
        return new CurrentUser(claim.userId(), claim.username(), claim.ticket(), null);
    }

    /**
     * 消费票据 — 单次使用, 原子 remove.
     *
     * @return 有效载荷; 无效 / 过期 / 已使用返回 null
     */
    public DownloadClaim claim(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return null;
        }
        DownloadClaim claim = tickets.remove(ticket);
        if (claim == null || expired(claim)) {
            return null;
        }
        return claim;
    }

    private boolean expired(DownloadClaim claim) {
        Duration ttl = properties.getFile().getDownloadTicketTtl();
        return claim.createdAt().plus(ttl).isBefore(Instant.now());
    }

    private String newTicket() {
        byte[] buf = new byte[TICKET_BYTES];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    /** 过期票据兜底清理 — 免得只签不发时缓慢泄漏 (正常流程 claim 即删, 这是纯兜底) */
    @Scheduled(fixedDelay = 60_000)
    public void purgeExpired() {
        long before = tickets.size();
        tickets.values().removeIf(this::expired);
        long removed = before - tickets.size();
        if (removed > 0) {
            log.debug("[file] 清理过期下载票据 {} 张", removed);
        }
    }

    /** 供单测断言的当前票据数 */
    public int size() {
        return tickets.size();
    }

    /** 仅供测试: 直接放入载荷 (模拟过期场景, 绕过 issue 的当前时刻签发) */
    void forcePutForTest(DownloadClaim claim) {
        tickets.put(claim.ticket(), claim);
    }

    /** 统一错误入口 — 票据无效时下载端点直接 401, 不暴露区分 (不存在/过期/已用) */
    public static ResultCode unauthorized() {
        return ResultCode.UNAUTHORIZED;
    }
}
