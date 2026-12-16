package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.extern.slf4j.Slf4j;

import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 探测主机时区 (IANA zone id) 的共享工具.
 * <p>
 * 策略: 优先读 {@code /etc/timezone} (Debian/Ubuntu), 失败则解析 {@code /etc/localtime}
 * 软链接 (RHEL/CentOS), 再失败则输出 UTC 兜底.
 * <p>
 * 由 getExpireTime / resetExpiry 两个 Operation 共用: {@code chage -l} 输出的过期日期是
 * 主机当地时区的日期, 解析为 UTC 时刻需要主机时区. 探测失败不抛异常, 退化为 UTC 零点
 * (date-only, 无时区) — 调用方主流程不被阻断.
 *
 * @author Yanglf
 */
@Slf4j
public final class HostTimezoneProbe {

    private HostTimezoneProbe() {
        // utility class
    }

    /** 时区探测命令 (IANA zone id) */
    static final String TIMEZONE_COMMAND =
            "cat /etc/timezone 2>/dev/null || "
            + "readlink -f /etc/localtime 2>/dev/null | sed 's|.*/zoneinfo/||' || "
            + "echo UTC";

    /** 时区探测命令超时 (ms) */
    static final long TIMEZONE_TIMEOUT_MS = 5_000L;

    /**
     * 探测主机时区. 失败 (命令异常 / 输出非法 / 未知 zone id) 时退化为 UTC, 不阻断调用方.
     *
     * @param connection 已建立的 SSH 连接
     * @return 主机时区, 探测失败时为 {@link ZoneOffset#UTC}
     */
    public static ZoneId detect(SshConnection connection) {
        try {
            SshConnection.CommandResult tzResult =
                    connection.exec(TIMEZONE_COMMAND, null, TIMEZONE_TIMEOUT_MS);
            if (tzResult.isSuccess() && tzResult.stdout() != null) {
                String tz = tzResult.stdout().trim();
                if (!tz.isEmpty()) {
                    ZoneId zone = ZoneId.of(tz);
                    log.debug("[HostTimezoneProbe] 主机时区探测成功: {}", zone);
                    return zone;
                }
            }
        } catch (Exception e) {
            log.debug("[HostTimezoneProbe] 主机时区探测失败, 退化为 UTC: {}", e.getMessage());
        }
        return ZoneOffset.UTC;
    }
}
