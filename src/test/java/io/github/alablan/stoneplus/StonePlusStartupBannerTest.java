package io.github.alablan.stoneplus;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 启动横幅输出契约 (纯单测, 不启 Spring 上下文).
 * <p>
 * 为什么值得为一段 print 写测试: 这里是全项目唯一把"本次实际生效的配置"摊给人看的地方,
 * 而它过去恰好出过两类问题 —— ① 默认 {@code context-path="/"} 拼出 {@code //actuator/health};
 * ② 无条件打印"DEMO 模式: 鉴权已关闭"这种与事实相反的警告 (鉴权早已开启, CLAUDE.md 有记录).
 * 前者是显示缺陷, 后者会把人带偏 —— 两条都用用例钉住.
 *
 * @author Yanglf
 */
class StonePlusStartupBannerTest {

    private static final String AES_KEY = "fe520dc8f9e18c115c57d38bec96b355";

    @Test
    void 默认contextPath_不产生双斜杠() {
        MockEnvironment env = baseEnv();

        String out = capture(env);

        assertThat(out).contains("http://localhost:8080/actuator/health");
        assertThat(out).contains("http://localhost:8080/swagger-ui.html");
        assertThat(out).doesNotContain("http://localhost:8080//");
        // 同步演示入口已按用户要求从横幅移除, 钉住防止被顺手加回来
        assertThat(out).doesNotContain("/ssh/operations");
        assertThat(out).contains("Context Path").contains(": /");
    }

    @Test
    void 自定义contextPath_拼进所有入口且去尾部斜杠() {
        MockEnvironment env = baseEnv();
        env.setProperty("server.servlet.context-path", "/app/");

        String out = capture(env);

        assertThat(out).contains("http://localhost:8080/app/actuator/health");
        assertThat(out).contains("http://localhost:8080/app/swagger-ui.html");
    }

    @Test
    void 绑定具体地址时_Listen与URL都用该地址_并去掉通配提示() {
        MockEnvironment env = baseEnv();
        env.setProperty("server.address", "127.0.0.1");

        String out = capture(env);

        assertThat(out).contains("127.0.0.1:8080");
        assertThat(out).contains("http://127.0.0.1:8080/actuator/health");
        assertThat(out).doesNotContain("(所有网卡)");
    }

    @Test
    void 未配绑定地址时_如实显示绑所有网卡() {
        String out = capture(baseEnv());

        assertThat(out).contains("0.0.0.0:8080").contains("(所有网卡)");
    }

    @Test
    void 安全项默认全开_且不打印任何WARN() {
        String out = capture(baseEnv());

        // 与 @ConditionalOnProperty 的默认值一致
        assertThat(out).contains("Auth Filter").contains("ON ");
        assertThat(out).contains("RBAC").contains("ON ");
        // terminal.enabled 是唯一 matchIfMissing=false 的开关
        assertThat(out).contains("WebShell").contains("OFF");
        assertThat(out).contains("SSH Client").contains("ON ");
        // 没有关闭项 → 一句警告都不该出现 (历史 bug: 无条件喊"鉴权已关闭")
        assertThat(out).doesNotContain("[WARN]");
    }

    @Test
    void 安全项被关闭时_打出对应告警() {
        MockEnvironment env = baseEnv();
        env.setProperty("stone-plus.auth.filter-enabled", "false");
        env.setProperty("stone-plus.auth.rbac-enabled", "FALSE");

        String out = capture(env);

        // 大小写不敏感 —— 与 @ConditionalOnProperty 判定对齐, 否则横幅会误报开关态
        assertThat(out).contains("Auth Filter").contains("OFF");
        assertThat(out).contains("[WARN] 登录鉴权未开启");
        assertThat(out).contains("[WARN] 角色校验未开启");
    }

    @Test
    void 开关值非法时_退化为关闭而不是让横幅抛异常() {
        MockEnvironment env = baseEnv();
        env.setProperty("stone-plus.auth.filter-enabled", "yes");

        String out = capture(env);

        // Boolean.parseBoolean("yes") = false —— 与 havingValue="true" 一致地判为关闭
        assertThat(out).contains("Auth Filter").contains("OFF");
        assertThat(out).contains("[WARN]");
    }

    @Test
    void AESkey_只打脱敏摘要_不打明文() {
        String out = capture(baseEnv());

        assertThat(out).contains("fe52***b355");
        assertThat(out).doesNotContain(AES_KEY);
    }

    @Test
    void 带参数的jdbcUrl_折行且参数一个不少() {
        String out = capture(baseEnv());

        assertThat(out).contains("jdbc:mysql://127.0.0.1:3306/stone_plus");
        assertThat(out).contains("?useUnicode=true&useSSL=false");
    }

    @Test
    void 分组标题齐全() {
        String out = capture(baseEnv());

        assertThat(out).contains("[运行]").contains("[数据源]").contains("[安全]")
                .contains("[运行时]").contains("[入口]");
    }

    // ============== helper ==============

    private MockEnvironment baseEnv() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        env.setProperty("spring.application.name", "stone-plus");
        env.setProperty("server.port", "8080");
        env.setProperty("spring.datasource.url",
                "jdbc:mysql://127.0.0.1:3306/stone_plus?useUnicode=true&useSSL=false");
        env.setProperty("spring.datasource.username", "stone_plus");
        env.setProperty("stone-plus.crypto.aes-key", AES_KEY);
        return env;
    }

    /** 横幅走 System.out, 捕获后按 UTF-8 还原 (中文字符不能按平台编码读) */
    private String capture(MockEnvironment env) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
            StonePlusApplication.printStartupBanner(env);
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
