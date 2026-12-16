package io.github.alablan.stoneplus.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UserAgentParser 单测 (基于 hutool UserAgentUtil).
 *
 * @author Yanglf
 */
class UserAgentParserTest {

    private final UserAgentParser parser = new UserAgentParser();

    @Test
    void parse_chrome_windows_returns_pc_chrome_windows() {
        String ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
        var parsed = parser.parse(ua);
        assertThat(parsed.device()).isEqualTo("PC");
        assertThat(parsed.browser()).contains("Chrome");
        assertThat(parsed.os()).contains("Windows");
    }

    @Test
    void parse_safari_mac_returns_pc_safari_mac() {
        String ua = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15";
        var parsed = parser.parse(ua);
        assertThat(parsed.device()).isEqualTo("PC");
        assertThat(parsed.browser()).contains("Safari");
        // hutool 5.8.32 报告 OS 名为 "OSX" — 用 contains 兼容
        assertThat(parsed.os()).containsIgnoringCase("OSX");
    }

    @Test
    void parse_mobile_chrome_returns_mobile() {
        String ua = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";
        var parsed = parser.parse(ua);
        assertThat(parsed.device()).isEqualTo("Mobile");
        assertThat(parsed.browser()).contains("Chrome");
    }

    @Test
    void parse_ipad_returns_tablet() {
        String ua = "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";
        var parsed = parser.parse(ua);
        assertThat(parsed.device()).isEqualTo("Tablet");
    }

    @Test
    void parse_null_returns_unknown() {
        var parsed = parser.parse(null);
        assertThat(parsed.device()).isEqualTo("Unknown");
        assertThat(parsed.browser()).isEqualTo("Unknown");
        assertThat(parsed.os()).isEqualTo("Unknown");
    }

    @Test
    void parse_blank_returns_unknown() {
        var parsed = parser.parse("   ");
        assertThat(parsed.device()).isEqualTo("Unknown");
        assertThat(parsed.browser()).isEqualTo("Unknown");
        assertThat(parsed.os()).isEqualTo("Unknown");
    }
}