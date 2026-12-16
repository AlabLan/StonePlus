package io.github.alablan.stoneplus.terminal.redact;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * URL 内嵌凭据 — {@code curl -u user:pass} 与 {@code https://user:pass@host}.
 * <p>
 * 这类凭据藏在"值"里而不是参数名后面, 单独一个节点处理.
 *
 * @author Yanglf
 */
@Component
public class UrlCredentialRedactor implements CommandRedactor {

    /** curl -u user:pass → user:****** (保留用户名, 抹密码) */
    private static final Pattern CURL_U =
            Pattern.compile("(-u\\s+)([^:\\s]+):([^\\s]+)");

    /** https://user:pass@host → https://user:******@host */
    private static final Pattern URL_EMBEDDED =
            Pattern.compile("(https?://)([^/@\\s:]+):([^@\\s]+)@");

    @Override
    public String redact(String command) {
        String masked = command;
        boolean hit = false;
        if (CURL_U.matcher(masked).find()) {
            masked = CURL_U.matcher(masked).replaceAll("$1$2:" + MASK);
            hit = true;
        }
        if (URL_EMBEDDED.matcher(masked).find()) {
            masked = URL_EMBEDDED.matcher(masked).replaceAll("$1$2:" + MASK + "@");
            hit = true;
        }
        return hit ? masked : null;
    }
}
