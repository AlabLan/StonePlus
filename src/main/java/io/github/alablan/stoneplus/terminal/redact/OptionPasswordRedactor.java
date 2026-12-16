package io.github.alablan.stoneplus.terminal.redact;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 通用选项式密码 — {@code -p<值>} / {@code -p <值>} / {@code --password=<值>}.
 * <p>
 * 覆盖: {@code mysql -proot} / {@code redis-cli -a xxx} 归入 {@code -p} 家族不算,
 * 但 {@code -a} 系列暂不覆盖 (逐步加, 别一次铺太大面).
 * <p>
 * <b>已知误伤</b>: {@code ssh -p 2222} (端口) 会被抹成 {@code -p ******}.
 * 这是刻意接受的取舍 — 端口被抹只影响审计可读性, 密码漏抹是安全事故,
 * 两个方向的错误代价不对称.
 *
 * @author Yanglf
 */
@Component
public class OptionPasswordRedactor implements CommandRedactor {

    /** --password=xxx / --password xxx */
    private static final Pattern LONG_OPT =
            Pattern.compile("(--password)(?:=|\\s+)(\\S+)");

    /** -pxxx (无空格, mysql 风格) */
    private static final Pattern SHORT_GLUED =
            Pattern.compile("(\\s-p)(\\S+)");

    /** -p xxx (有空格) */
    private static final Pattern SHORT_SPACED =
            Pattern.compile("(\\s-p\\s+)(\\S+)");

    @Override
    public String redact(String command) {
        String masked = command;
        boolean hit = false;
        if (LONG_OPT.matcher(masked).find()) {
            masked = LONG_OPT.matcher(masked).replaceAll("$1=" + MASK);
            hit = true;
        }
        if (SHORT_GLUED.matcher(masked).find()) {
            masked = SHORT_GLUED.matcher(masked).replaceAll("$1" + MASK);
            hit = true;
        }
        if (SHORT_SPACED.matcher(masked).find()) {
            masked = SHORT_SPACED.matcher(masked).replaceAll("$1" + MASK);
            hit = true;
        }
        return hit ? masked : null;
    }
}
