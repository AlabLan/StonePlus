package io.github.alablan.stoneplus.permission.config;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * ABAC 规则自定义函数纯逻辑 (ipMatch / timeBetween / dateBetween).
 * <p>
 * 契约: <b>入参非法一律 false</b> (fail-closed), 不抛异常; 单测直接打这类静态方法,
 * Aviator 包装层 ({@code permission/config/aviator/}) 只做参数解包.
 * 时间语义: now 支持 epoch 毫秒 (Number/数字字符串) 与 ISO-8601 字符串;
 * 时区取系统默认 (与 {@code EnvComputedAttributeProvider} 一致).
 *
 * @author Yanglf
 */
public final class RuleFunctions {

    private RuleFunctions() {
    }

    // ============ ipMatch ============

    /**
     * IPv4 匹配: cidr 支持 {@code a.b.c.d/n} 或精确地址.
     */
    public static boolean ipMatch(String ip, String cidr) {
        if (ip == null || ip.isBlank() || cidr == null || cidr.isBlank()) {
            return false;
        }
        long ipVal = parseIpv4(ip.trim());
        if (ipVal < 0) {
            return false;
        }
        String target = cidr.trim();
        int slash = target.indexOf('/');
        if (slash < 0) {
            long exact = parseIpv4(target);
            return exact >= 0 && exact == ipVal;
        }
        long network = parseIpv4(target.substring(0, slash));
        if (network < 0) {
            return false;
        }
        int prefix;
        try {
            prefix = Integer.parseInt(target.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return false;
        }
        if (prefix < 0 || prefix > 32) {
            return false;
        }
        long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return (ipVal & mask) == (network & mask);
    }

    /** a.b.c.d → 32 位无符号值 (long); 非法返回 -1. */
    private static long parseIpv4(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) {
            return -1;
        }
        long value = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3 || !part.chars().allMatch(Character::isDigit)) {
                return -1;
            }
            int octet;
            try {
                octet = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (octet < 0 || octet > 255) {
                return -1;
            }
            value = (value << 8) | octet;
        }
        return value & 0xFFFFFFFFL;
    }

    // ============ timeBetween ============

    /**
     * 当日时间窗 (含首尾): start/end 为 {@code HH:mm[:ss]}; start &gt; end 视为跨零点
     * (如 22:00-06:00). now 为 epoch 毫秒/ISO 字符串.
     */
    public static boolean timeBetween(Object now, String start, String end) {
        Instant instant = toInstant(now);
        if (instant == null) {
            return false;
        }
        LocalTime startT = parseTimeOfDay(start);
        LocalTime endT = parseTimeOfDay(end);
        if (startT == null || endT == null) {
            return false;
        }
        LocalTime at = LocalDateTime.ofInstant(instant, ZoneId.systemDefault()).toLocalTime();
        if (!at.isBefore(startT) && !at.isAfter(endT)) {
            return true; // 常规区间 [start, end]
        }
        // 跨零点: >= start 或 <= end
        return startT.isAfter(endT) && (!at.isBefore(startT) || !at.isAfter(endT));
    }

    private static LocalTime parseTimeOfDay(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        if (!t.matches("^\\d{2}:\\d{2}(:\\d{2})?$")) {
            return null;
        }
        try {
            return LocalTime.parse(t, DateTimeFormatter.ISO_LOCAL_TIME);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ============ dateBetween ============

    /**
     * 日期区间 (闭区间): start/end 为 {@code yyyy-MM-dd} 或 ISO 日期时间;
     * 纯日期 start=当日 00:00:00, end=次日 00:00:00(不含). now 为 epoch 毫秒/ISO 字符串.
     */
    public static boolean dateBetween(Object now, String start, String end) {
        Instant instant = toInstant(now);
        if (instant == null) {
            return false;
        }
        ZonedDateTime startZ = parseLowerBound(start);
        ZonedDateTime endZ = parseUpperBound(end);
        if (startZ == null || endZ == null) {
            return false;
        }
        ZonedDateTime at = instant.atZone(ZoneId.systemDefault());
        return !at.isBefore(startZ) && at.isBefore(endZ);
    }

    /** 下界: 纯日期 → 当日 00:00; ISO 日期时间 → 其本身. */
    private static ZonedDateTime parseLowerBound(String text) {
        ZonedDateTime z = parseDateTimeLenient(text);
        if (z != null) {
            return z;
        }
        LocalDate date = parseLocalDate(text);
        return date == null ? null : date.atStartOfDay(ZoneId.systemDefault());
    }

    /** 上界: 纯日期 → 次日 00:00(不含); ISO 日期时间 → 加 1 纳秒近似闭区间 → 用 isBefore(exclusive+1ms). */
    private static ZonedDateTime parseUpperBound(String text) {
        ZonedDateTime z = parseDateTimeLenient(text);
        if (z != null) {
            return z.plusNanos(1); // 闭区间语义
        }
        LocalDate date = parseLocalDate(text);
        return date == null ? null : date.plusDays(1).atStartOfDay(ZoneId.systemDefault());
    }

    private static LocalDate parseLocalDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        if (!t.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
            return null;
        }
        try {
            return LocalDate.parse(t, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static ZonedDateTime parseDateTimeLenient(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        try {
            return OffsetDateTime.parse(t).toZonedDateTime();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDateTime.parse(t).atZone(ZoneId.systemDefault());
        } catch (DateTimeParseException ignored) {
        }
        return null;
    }

    // ============ now 归一化 ============

    /** epoch 毫秒 (Number / 纯数字字符串) 或 ISO-8601 字符串 → Instant; 非法 null. */
    public static Instant toInstant(Object now) {
        if (now instanceof Instant instant) {
            return instant;
        }
        if (now instanceof Number number) {
            long millis = number.longValue();
            if (millis <= 0) {
                return null;
            }
            return Instant.ofEpochMilli(millis);
        }
        if (now instanceof String text && !text.isBlank()) {
            String t = text.trim();
            if (t.matches("^\\d+$")) {
                try {
                    return Instant.ofEpochMilli(Long.parseLong(t));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            try {
                return Instant.parse(t);
            } catch (DateTimeParseException ignored) {
            }
            try {
                return OffsetDateTime.parse(t).toInstant();
            } catch (DateTimeParseException ignored) {
            }
            try {
                return LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant();
            } catch (DateTimeParseException ignored) {
            }
            try {
                LocalDate date = LocalDate.parse(t);
                return date.atStartOfDay(ZoneId.systemDefault()).toInstant();
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }
}
