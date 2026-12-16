package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.ops.getexpiretime.ChageOutputParser;
import io.github.alablan.stoneplus.host.ops.getexpiretime.ChageOutputParser.ParseResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ChageOutputParser} 单元测试.
 * <p>
 * chage -l <user> 多行文本解析, 覆盖矩阵:
 * <ul>
 *   <li>正常 7 行输出 (各字段都在)</li>
 *   <li>只关心 Password expires 一行 (其他字段缺失也能解析)</li>
 *   <li>特殊值: never / 未来日期 / 过去日期 (过去日期解析为 success, "已过期" 状态由前端比较)</li>
 *   <li>两种日期格式: 老 chage 的 {@code MMM d, yyyy} + 新版 chage 的 ISO-8601</li>
 *   <li><b>中文 locale 输出</b> (LANG=zh_CN.UTF-8): 标签「密码过期时间」+ 全角冒号「：」+
 *       never「从不」+ 日期「10月 08, 2026」— 见 {@code ChineseOutput}</li>
 *   <li>错误输出: chage 不存在 / 命令不存在 / 输出为空 / 字段缺失</li>
 * </ul>
 * <p>
 * 这是 contract — parser 行为改变需同步更新本测试 + SPEC.
 *
 * @author Yanglf
 */
class ChageOutputParserTest {

    // ============== 成功路径: never ==============

    @Test
    @DisplayName("Password expires : never → neverExpire=true, expireTime=null, failureReason=null")
    void parseNever_returnsTrueWithoutExpireTime() {
        String stdout = """
                Last password change                                    : Jan 01, 2024
                Password expires                                        : never
                Password inactive                                       : never
                Account expires                                         : never
                Minimum number of days between password change          : 0
                Maximum number of days between password change          : 99999
                Number of days of warning before password expires       : 7
                """;

        ParseResult r = ChageOutputParser.parse(stdout);

        assertThat(r.neverExpire()).isTrue();
        assertThat(r.expireTime()).isNull();
        assertThat(r.failureReason()).isNull();
        assertThat(r.success()).isTrue();
    }

    // ============== 成功路径: 未来日期 ==============

    @Test
    @DisplayName("Password expires : Dec 31, 2099 → expireTime=2099-12-31T00:00:00Z, neverExpire=false")
    void parseFutureDate_returnsExpireTime() {
        // 用 2099 锚定未来日期, 避免依赖系统时钟
        String stdout = """
                Last password change                                    : Jan 01, 2024
                Password expires                                        : Dec 31, 2099
                Password inactive                                       : never
                Account expires                                         : never
                Minimum number of days between password change          : 0
                Maximum number of days between password change          : 90
                Number of days of warning before password expires       : 7
                """;

        ParseResult r = ChageOutputParser.parse(stdout);

        assertThat(r.neverExpire()).isFalse();
        assertThat(r.expireTime()).isEqualTo(LocalDate.of(2099, 12, 31).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(r.failureReason()).isNull();
        assertThat(r.success()).isTrue();
    }

    @Test
    @DisplayName("ISO-8601 格式 (新版 chage): Password expires : 2099-12-31 → 解析为 UTC 00:00")
    void parseIso8601Date_returnsExpireTime() {
        String stdout = """
                Last password change                                    : 2024-01-01
                Password expires                                        : 2099-12-31
                Password inactive                                       : never
                Account expires                                         : never
                Minimum number of days between password change          : 0
                Maximum number of days between password change          : 90
                Number of days of warning before password expires       : 7
                """;

        ParseResult r = ChageOutputParser.parse(stdout);

        assertThat(r.neverExpire()).isFalse();
        assertThat(r.expireTime()).isEqualTo(LocalDate.of(2099, 12, 31).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(r.success()).isTrue();
    }

    @Test
    @DisplayName("最短输出: 只有 Password expires 一行也能解析")
    void parseMinimalOutput_onlyExpireLine() {
        String stdout = "Password expires : Dec 31, 2099\n";

        ParseResult r = ChageOutputParser.parse(stdout);

        assertThat(r.neverExpire()).isFalse();
        assertThat(r.expireTime()).isEqualTo(LocalDate.of(2099, 12, 31).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(r.success()).isTrue();
    }

    // ============== 成功路径: 中文 locale 输出 (LANG=zh_CN.UTF-8) ==============

    /**
     * 中文 locale 下 chage 输出不再只有「值」变中文, <b>标签、never、日期格式、分隔符全变</b>:
     * <ul>
     *   <li>标签 {@code Password expires} → 「密码过期时间」</li>
     *   <li>分隔符半角 ':' → <b>全角「：」</b> (U+FF1A)</li>
     *   <li>{@code never} → 「从不」</li>
     *   <li>日期 {@code %b %d, %Y} 里 {@code %b} 被本地化 → 「10月 08, 2026」</li>
     * </ul>
     * 样本来自真实主机实测 (2026-09-21).
     */
    @Nested
    @DisplayName("中文输出: 标签「密码过期时间」+ 全角冒号 + 「从不」+ 「10月 08, 2026」")
    class ChineseOutput {

        /** 真实样本 (tab 填充, 全角冒号) */
        private static final String CHAGE_ZH = """
                最近一次密码修改时间\t\t\t\t\t：7月 10, 2026
                密码过期时间\t\t\t\t\t：10月 08, 2026
                密码失效时间\t\t\t\t\t：从不
                帐户过期时间\t\t\t\t\t\t：从不
                两次改变密码之间相距的最小天数\t\t：0
                两次改变密码之间相距的最大天数\t\t：90
                在密码过期之前警告的天数\t：30
                """;

        @Test
        @DisplayName("中文 '密码过期时间 : 10月 08, 2026' → expireTime=2026-10-08T00:00:00Z")
        void chineseDate_parsesExpireTime() {
            ParseResult r = ChageOutputParser.parse(CHAGE_ZH);

            assertThat(r.success()).isTrue();
            assertThat(r.neverExpire()).isFalse();
            assertThat(r.expireTime()).isEqualTo(
                    LocalDate.of(2026, 10, 8).atStartOfDay(ZoneOffset.UTC).toInstant());
            assertThat(r.failureReason()).isNull();
        }

        @Test
        @DisplayName("标签整行锚定: 不误命中「在密码过期之前警告的天数 : 30」")
        void chineseWarningLine_notMistakenForExpireLine() {
            // 警告天数行也含「密码过期」子串 — 若用 contains 匹配会拿到值 "30" 并解析失败
            String stdout = """
                    密码过期时间\t\t\t\t\t：10月 08, 2026
                    在密码过期之前警告的天数\t：30
                    """;

            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.success()).isTrue();
            assertThat(r.expireTime()).isEqualTo(
                    LocalDate.of(2026, 10, 8).atStartOfDay(ZoneOffset.UTC).toInstant());
        }

        @Test
        @DisplayName("中文 never: '密码过期时间 : 从不' → neverExpire=true + expireTime=null")
        void chineseNever_returnsNeverExpire() {
            String stdout = """
                    最近一次密码修改时间\t\t\t\t\t：7月 10, 2026
                    密码过期时间\t\t\t\t\t：从不
                    """;

            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.success()).isTrue();
            assertThat(r.neverExpire()).isTrue();
            assertThat(r.expireTime()).isNull();
        }

        @Test
        @DisplayName("中文输出 + 主机时区 Asia/Shanghai: 10月 08 → 2026-10-07T16:00:00Z")
        void chineseDate_withHostZone_convertsToUtc() {
            ParseResult r = ChageOutputParser.parse(CHAGE_ZH, ZoneId.of("Asia/Shanghai"));

            assertThat(r.success()).isTrue();
            assertThat(r.expireTime()).isEqualTo(Instant.parse("2026-10-07T16:00:00Z"));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "密码过期时间 : 10月 08, 2026",      // 半角冒号 + 中文标签 (部分发行版形态)
                "密码过期时间：2026年10月08日",         // 中文年月日
                "密码过期时间：10月 8, 2026",          // 日不补零
                "密码过期时间：10 月 08 , 2026"        // 标签/数值间多空格
        })
        @DisplayName("中文变体形态 (半角冒号 / 年月日 / 日不补零 / 多空格) 均可解析")
        void chineseVariants_allParsed(String stdout) {
            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.success()).isTrue();
            assertThat(r.expireTime()).isEqualTo(
                    LocalDate.of(2026, 10, 8).atStartOfDay(ZoneOffset.UTC).toInstant());
        }

        @Test
        @DisplayName("中文值不可解析 ('昨天') → failure 且 failureReason 含原值")
        void chineseUnparsableValue_failure() {
            ParseResult r = ChageOutputParser.parse("密码过期时间：昨天\n");

            assertThat(r.success()).isFalse();
            assertThat(r.expireTime()).isNull();
            assertThat(r.failureReason()).isNotNull().contains("昨天");
        }

        @Test
        @DisplayName("中文日期越界 ('13月 40, 2026') → failure 而不是抛异常")
        void chineseInvalidDate_failure() {
            ParseResult r = ChageOutputParser.parse("密码过期时间：13月 40, 2026\n");

            assertThat(r.success()).isFalse();
            assertThat(r.failureReason()).isNotNull().contains("13月 40, 2026");
        }

        @Test
        @DisplayName("中文输出但字段值为空行 → failure (不误判为 never)")
        void chineseBlankValue_isNotNever() {
            ParseResult r = ChageOutputParser.parse("密码过期时间：\n");

            assertThat(r.success()).isFalse();
            assertThat(r.neverExpire()).isFalse();
        }
    }

    // ============== 成功路径: 过去日期 ==============

    @Test
    @DisplayName("Password expires 为过去日期 → 解析为 success (前端自行判断 '已过期')")
    void parsePastDate_isSuccessWithExpireTime() {
        // 过去日期不作为失败处理 — 解析成功 = 我们已经拿到答案, 是 success
        // "密码已过期" 状态由前端比较 expire_time < now() 展示
        // PASSWORD_EXPIRED 分类在 SSH 登录失败时由 FailureCategory.classifyFromThrowable 处理
        String stdout = """
                Last password change                                    : Jan 01, 1970
                Password expires                                        : Jan 01, 1970
                Password inactive                                       : never
                Account expires                                         : never
                Minimum number of days between password change          : 0
                Maximum number of days between password change          : 90
                Number of days of warning before password expires       : 7
                """;

        ParseResult r = ChageOutputParser.parse(stdout);

        assertThat(r.neverExpire()).isFalse();
        assertThat(r.expireTime()).isEqualTo(LocalDate.of(1970, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(r.success()).isTrue();
        assertThat(r.failureReason()).isNull();
    }

    // ============== 失败路径 ==============

    @Nested
    @DisplayName("失败路径: stdout 不可解析")
    class FailurePaths {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {
                "   ",                                    // 仅空白
                "\n\n\n",                                // 仅换行
                "random garbage without expected fields"  // 无 Password expires 字段
        })
        @DisplayName("stdout 缺失 / 空白 / 无 Password expires 行 → failureReason 不为空")
        void parseInvalidOutput_marksFailure(String stdout) {
            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.neverExpire()).isFalse();
            assertThat(r.expireTime()).isNull();
            assertThat(r.failureReason()).isNotNull().isNotBlank();
            assertThat(r.success()).isFalse();
        }

        @Test
        @DisplayName("Password expires 行格式无法识别 → failureReason 包含原值")
        void parseUnrecognizedDateFormat() {
            String stdout = """
                    Last password change                                    : Jan 01, 2024
                    Password expires                                        : yesterday lol
                    Password inactive                                       : never
                    Account expires                                         : never
                    """;

            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.neverExpire()).isFalse();
            assertThat(r.expireTime()).isNull();
            // failureReason 至少要包含原值, 便于运维定位 chage 输出格式异常
            assertThat(r.failureReason()).isNotNull().contains("yesterday lol");
        }

        @Test
        @DisplayName("Password expires 字段值为 'unknown' (少见场景) → failureReason")
        void parseUnknownValue() {
            String stdout = "Password expires : unknown\n";

            ParseResult r = ChageOutputParser.parse(stdout);

            assertThat(r.neverExpire()).isFalse();
            assertThat(r.expireTime()).isNull();
            assertThat(r.failureReason()).isNotNull();
        }
    }

    // ============== Instant 转换合理性 ==============

    @Test
    @DisplayName("解析出的 expireTime 一定是 UTC Instant (ZoneOffset.UTC, 00:00:00)")
    void parseResult_isAlwaysUtc() {
        Instant result = ChageOutputParser.parse("Password expires : Dec 31, 2099\n").expireTime();

        assertThat(result).isNotNull();
        assertThat(result.getNano()).isZero();
        assertThat(result.atOffset(ZoneOffset.UTC).toLocalTime()).isEqualTo(java.time.LocalTime.MIDNIGHT);
    }
}