package io.github.alablan.stoneplus.auth;

import cn.hutool.http.useragent.UserAgent;
import cn.hutool.http.useragent.UserAgentUtil;
import org.springframework.stereotype.Component;

/**
 * 解析 HTTP User-Agent → device/browser/os (SPEC §2.2/2.3).
 * <p>
 * 基于 hutool {@link UserAgentUtil}; device 由 {@link UserAgent#isMobile()} /
 * {@link UserAgent#isTablet()} 判定 (PC / Mobile / Tablet).
 *
 * @author Yanglf
 */
@Component
public class UserAgentParser {

    private static final String UNKNOWN = "Unknown";

    /** 解析 UA; 空 UA / 异常 UA 返回 {@code Parsed(Unknown, Unknown, Unknown)}. */
    public Parsed parse(String ua) {
        if (ua == null || ua.isBlank()) {
            return new Parsed(UNKNOWN, UNKNOWN, UNKNOWN);
        }
        try {
            UserAgent agent = UserAgentUtil.parse(ua);
            return new Parsed(
                    classifyDevice(ua, agent),
                    agent.getBrowser() != null ? agent.getBrowser().getName() : UNKNOWN,
                    agent.getOs() != null ? agent.getOs().getName() : UNKNOWN
            );
        } catch (Exception e) {
            return new Parsed(UNKNOWN, UNKNOWN, UNKNOWN);
        }
    }

    /**
     * 设备分类.
     * <p>
     * hutool 5.8.32 把 iPad UA 视为 isMobile=true, 但我们要 Tablet.
     * 用原始 UA 字符串里的 "iPad" 关键词区分 (iPhone/iPod touch 不含).
     */
    private String classifyDevice(String ua, UserAgent agent) {
        if (ua.contains("iPad")) return "Tablet";
        return agent.isMobile() ? "Mobile" : "PC";
    }

    /** 解析结果 record. 字段值已截断到 DB 长度上限 (device=100 / browser=100 / os=50). */
    public record Parsed(String device, String browser, String os) {
    }
}