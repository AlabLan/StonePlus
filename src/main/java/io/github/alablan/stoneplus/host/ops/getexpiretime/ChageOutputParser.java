package io.github.alablan.stoneplus.host.ops.getexpiretime;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 {@code chage -l <user>} 命令输出.
 * <p>
 * chage 输出 4-7 行, 我们只关心过期时间字段 — 英文 {@code Password expires}, 中文「密码过期时间」. 例:
 * <pre>
 * Last password change                                    : Jan 01, 2024
 * Password expires                                        : Jul 14, 2026
 * Password inactive                                       : never
 * Account expires                                         : never
 * Minimum number of days between password change          : 0
 * Maximum number of days between password change          : 90
 * Number of days of warning before password expires       : 7
 * </pre>
 * <p>
 * 输出特点 — <b>整条输出随远端 locale 变化, 中英双语都必须认</b>:
 * <ul>
 *   <li>字段名与值之间是「冒号 + 若干水平空白」, 填充宽度不固定</li>
 *   <li>中文 locale (LANG=zh_CN.UTF-8) 下标签、never、日期全部中文化, 且分隔符变成
 *       <b>全角冒号「：」</b>(U+FF1A). 实测样本:
 *       <pre>
 * 最近一次密码修改时间                                    ：7月 10, 2026
 * 密码过期时间                                            ：10月 08, 2026
 * 密码失效时间                                            ：从不
 * 帐户过期时间                                            ：从不
 * 在密码过期之前警告的天数                                ：30
 *       </pre>
 *       注意「在密码过期之前警告的天数」也含「密码过期」子串, 因此标签必须整行锚定</li>
 *   <li>老 chage 的日期模板是 {@code "%b %d, %Y"}: 英文 locale 输出 {@code Jul 14, 2026};
 *       中文 locale 只有 {@code %b} 被本地化, 输出 {@code 7月 10, 2026}</li>
 *   <li>新版 chage (util-linux 2.34+) 用 ISO {@code yyyy-MM-dd} (语言无关)</li>
 *   <li>{@code never} / 中文「从不」表示永不过期</li>
 * </ul>
 * <p>
 * <b>上游加固</b>: 三个 op 的 chage 读取命令都已加 {@code LC_ALL=C} 前缀
 * (见 {@code GetExpireTimeOperation.CHAGE_COMMAND_TEMPLATE} 与
 * {@code ResetExpiryCommands.CHAGE_LIST_*}), 正常情况下远端返回英文.
 * 本类的多语言支持是<b>兜底</b> — sudoers 丢弃该变量、老任务配置、其它调用路径都可能仍给中文输出.
 * <p>
 * 解析失败统一返回带 {@link ParseResult#failureReason()} 的失败结果, 不抛异常 — 调用方
 * (Task) 需要把失败原因传给 {@code TaskResult.fail}, 抛异常会污染 {@code FailureCategory} 分类.
 * <p>
 * <b>UTC 约定</b>: 解析出的 {@code expireTime} 总是将主机当地日期的零点换算为 UTC 时刻.
 * 例如主机时区为 Asia/Shanghai, 过期日期 2026-09-13 → 存储 "2026-09-12 16:00:00" (UTC).
 * 若无法获取主机时区, 退化为 UTC 零点 (date-only, 无时区).
 *
 * @author Yanglf
 */
public final class ChageOutputParser {

    /**
     * 匹配过期时间行 (多行模式), 兼容英文与中文两种输出.
     * <p>
     * 两个必须注意的点:
     * <ul>
     *   <li><b>必须整行锚定标签</b> — 中文的「在密码过期之前警告的天数」同样含「密码过期」子串,
     *       用 contains 匹配会命中警告天数那一行 (值 "30" 解析失败); 行首锚定 + 紧跟冒号才唯一</li>
     *   <li><b>冒号兼容半角与全角</b> — util-linux 的 zh_CN 翻译用全角「：」(U+FF1A),
     *       只认半角 ':' 会直接匹配不到整行</li>
     * </ul>
     */
    private static final Pattern EXPIRES_LINE = Pattern.compile(
            "^[ \\t]*(?:Password expires|密码过期时间)[ \\t]*[:：][ \\t]*(.+?)[ \\t]*$",
            Pattern.MULTILINE);

    /**
     * never 同义值 (大小写不敏感比较).
     * <p>
     * 英文 {@code never}; 中文取自 util-linux zh_CN 翻译「从不」(实测样本),
     * 「永不」为其常见变体一并兜住.
     */
    private static final List<String> NEVER_VALUES = List.of("never", "从不", "永不");

    /** 新版 chage 输出格式: "2026-07-14" (语言无关) */
    private static final Pattern ISO_DATE = Pattern.compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$");

    /** 中文年月日格式: "2026年07月14日" (部分发行版/工具链的中文日期形态) */
    private static final Pattern CJK_DATE = Pattern.compile(
            "^(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日$");

    /**
     * 中文缩写月 + 西式「月 日, 年」: "7月 10, 2026".
     * <p>
     * 老 chage 的 strftime 模板是 {@code "%b %d, %Y"}, 只有 {@code %b} 会被本地化 —
     * 中文 locale 下变成「7月」(无前导零), 日与年为原样 (日保留零填充: "10月 08, 2026").
     */
    private static final Pattern CJK_ABBR_DATE = Pattern.compile(
            "^(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*,\\s*(\\d{4})$");

    /** 英文缩写月: "Jul 14, 2026" (英文 locale 下的老 chage 输出) */
    private static final DateTimeFormatter EN_SHORT_DATE = DateTimeFormatter.ofPattern(
            "MMM d, yyyy", Locale.ENGLISH);

    /** 英文全月名: "July 14, 2026" (少见, 兜底) */
    private static final DateTimeFormatter EN_FULL_DATE = DateTimeFormatter.ofPattern(
            "MMMM d, yyyy", Locale.ENGLISH);

    private ChageOutputParser() {
        // utility class
    }

    /**
     * 解析 {@code chage -l <user>} 的 stdout (默认按 UTC 零点解释日期).
     *
     * @param stdout chage 命令的 stdout (可能为 null / 空白)
     * @return 解析结果
     */
    public static ParseResult parse(String stdout) {
        return parse(stdout, ZoneOffset.UTC);
    }

    /**
     * 解析 {@code chage -l <user>} 的 stdout, 按主机时区将日期零点换算为 UTC.
     * <p>
     * chage 输出的过期日期是主机当地时区的日期. 例如主机在 Asia/Shanghai,
     * "Password expires: Sep 13, 2026" 表示密码在北京时间 2026-09-13 00:00:00 过期,
     * 换算为 UTC 即 2026-09-12T16:00:00Z.
     *
     * @param stdout   chage 命令的 stdout (可能为 null / 空白)
     * @param hostZone 主机时区 (无法获取时传 {@link ZoneOffset#UTC} 退化)
     * @return 解析结果 — 失败也返回 {@link ParseResult} (不抛异常)
     */
    public static ParseResult parse(String stdout, ZoneId hostZone) {
        if (stdout == null || stdout.isBlank()) {
            return ParseResult.failure("chage stdout 为空");
        }

        Matcher m = EXPIRES_LINE.matcher(stdout);
        if (!m.find()) {
            return ParseResult.failure("未找到 'Password expires' / '密码过期时间' 行");
        }

        String value = m.group(1).trim();
        if (value.isEmpty()) {
            return ParseResult.failure("过期时间字段值为空");
        }

        // 特殊值: never / 从不 (中文 locale)
        if (isNever(value)) {
            return ParseResult.never();
        }

        // 逐种尝试已知日期形态
        LocalDate date = tryParseDate(value);
        if (date == null) {
            return ParseResult.failure("无法解析日期: '" + value + "'");
        }

        Instant expireTime = date.atStartOfDay(hostZone).toInstant();

        // 过去日期不作为分类处理 — 解析成功 = 我们已经拿到答案, 是 success.
        // "密码已过期"状态由前端比较 expire_time < now() 展示,
        // SSH 登录时的 PASSWORD_EXPIRED 分类由 FailureCategory.classifyFromThrowable 处理.
        return ParseResult.success(expireTime);
    }

    /**
     * 逐种尝试已知日期形态 (越明确的越先试), 全部失败返回 null.
     * <p>
     * 覆盖形态:
     * <ul>
     *   <li>{@code 2026-07-14} — 新版 chage (util-linux 2.34+), 语言无关</li>
     *   <li>{@code 2026年07月14日} — 中文年月日</li>
     *   <li>{@code 7月 10, 2026} — 中文 locale 下的老 chage (%b 被本地化成「7月」)</li>
     *   <li>{@code Jul 14, 2026} / {@code July 14, 2026} — 英文 locale 下的老 chage</li>
     * </ul>
     *
     * @return 解析成功返回 {@link LocalDate}, 失败返回 null
     */
    private static LocalDate tryParseDate(String value) {
        LocalDate date = dateFrom(ISO_DATE, value, 1, 2, 3);
        if (date != null) {
            return date;
        }
        date = dateFrom(CJK_DATE, value, 1, 2, 3);
        if (date != null) {
            return date;
        }
        // 中文缩写月: 捕获组顺序是 月, 日, 年 (与 年, 月, 日 的形态不同)
        date = dateFrom(CJK_ABBR_DATE, value, 3, 1, 2);
        if (date != null) {
            return date;
        }
        return parseEnglishDate(value);
    }

    /**
     * 按「年组 / 月组 / 日组」从正则捕获组取数字构造日期.
     *
     * @return 不匹配或日期本身非法 (如 "13月" / "2月 30") 时返回 null
     */
    private static LocalDate dateFrom(Pattern pattern, String value,
                                      int yearGroup, int monthGroup, int dayGroup) {
        Matcher m = pattern.matcher(value);
        if (!m.matches()) {
            return null;
        }
        return safeDate(m.group(yearGroup), m.group(monthGroup), m.group(dayGroup));
    }

    /** 构造日期 — 月/日越界返回 null 而不是抛异常 (调用方需要的是"解析不了"这一事实) */
    private static LocalDate safeDate(String year, String month, String day) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
        } catch (NumberFormatException | DateTimeException e) {
            return null;
        }
    }

    /** 英文月名形态: 缩写优先 ("Jul"), 再试全名 ("July") */
    private static LocalDate parseEnglishDate(String value) {
        try {
            return LocalDate.parse(value, EN_SHORT_DATE);
        } catch (DateTimeParseException ignore) {
            // fall through
        }
        try {
            return LocalDate.parse(value, EN_FULL_DATE);
        } catch (DateTimeParseException ignore) {
            return null;
        }
    }

    /** never / 从不 判定 (大小写不敏感) */
    private static boolean isNever(String value) {
        for (String never : NEVER_VALUES) {
            if (never.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    // ============== ParseResult ==============

    /**
     * 解析结果. 不可变 record, 调用方根据 {@link #success()} 分支处理.
     *
     * @param neverExpire   true = 密码永不过期 (parse "Password expires : never" 时为 true)
     * @param expireTime    解析到的过期时间 (UTC 00:00:00); neverExpire=true 时为 null
     * @param failureReason 解析失败原因 (成功时为 null)
     */
    public record ParseResult(
            boolean neverExpire,
            Instant expireTime,
            String failureReason
    ) {

        /** 成功 = failureReason 为 null. 业务侧根据 neverExpire / expireTime 走不同落库分支 */
        public boolean success() {
            return failureReason == null;
        }

        // ---------- factory methods (语义清晰, 避免误用构造器) ----------

        /** never 路径: success + neverExpire=true + expireTime=null */
        public static ParseResult never() {
            return new ParseResult(true, null, null);
        }

        /** 成功路径: future date */
        public static ParseResult success(Instant expireTime) {
            return new ParseResult(false, expireTime, null);
        }

        /** 失败路径: failureReason 非空 */
        public static ParseResult failure(String reason) {
            return new ParseResult(false, null, reason);
        }
    }
}