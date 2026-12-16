package io.github.alablan.stoneplus.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * 从 {@link HttpServletRequest} 提取 IP + UA (SPEC §2.2/2.3).
 * <p>
 * IP 优先级: {@code X-Forwarded-For} (取第一个非 unknown) > {@code X-Real-IP} > {@code RemoteAddr}.
 * 字段值截断到 DB 长度上限 (IP=64, UA=100).
 *
 * @author Yanglf
 */
@Component
public class ClientInfoExtractor {

    private static final String UNKNOWN_IP = "unknown";
    private static final int IP_MAX = 64;
    private static final int UA_MAX = 100;

    public String extractIp(HttpServletRequest req) {
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            for (String ip : xff.split(",")) {
                String trimmed = ip.trim();
                if (!trimmed.isEmpty() && !UNKNOWN_IP.equalsIgnoreCase(trimmed)) {
                    return truncate(trimmed, IP_MAX);
                }
            }
        }
        String xri = req.getHeader("X-Real-IP");
        if (xri != null && !xri.isBlank()) {
            return truncate(xri.trim(), IP_MAX);
        }
        return truncate(req.getRemoteAddr(), IP_MAX);
    }

    public String extractUserAgent(HttpServletRequest req) {
        return truncate(req.getHeader("User-Agent"), UA_MAX);
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}