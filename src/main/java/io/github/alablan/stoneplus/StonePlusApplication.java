package io.github.alablan.stoneplus;

import io.github.alablan.stoneplus.common.util.CryptoUtils;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * StonePlus 启动入口.
 * <p>
 * 包扫描以本类所在包为根, 自动覆盖所有子包下的 Spring 组件.
 * <p>
 * 启动完成后打印一份横幅 (见 {@link #printStartupBanner}), 把"本次实际生效的配置"摊在终端上:
 * 数据源、AES key 来源、四个安全开关的真实状态、以及可直接点开的入口地址.
 * Spring Boot 自己的日志只报端口, 不含这些 —— 而它们恰恰是排查"功能莫名不可用"的起点.
 * <p>
 * <b>横幅走 {@code System.out}, 不进 logback 的 {@code logs/*.log}</b>,
 * 只在终端或 stdout 重定向文件里可见 (别在日志文件里找它).
 *
 * @author Yanglf
 * @since 0.1.0-DEMO
 */
@EnableAsync
@EnableScheduling
@SpringBootApplication
@MapperScan(
        basePackages = "io.github.alablan.stoneplus",
        markerInterface = BaseMapper.class)
public class StonePlusApplication {

    /** 横幅总宽 */
    private static final int WIDTH = 72;
    /** 键列宽 (对齐用) */
    private static final int KEY_WIDTH = 16;
    /** 键行缩进 */
    private static final String INDENT = "    ";
    /** 值的起始列 — 续行按此列缩进 */
    private static final int VALUE_COLUMN = INDENT.length() + KEY_WIDTH + " : ".length();
    /** 键值行格式 (由 KEY_WIDTH 派生, 避免改常量时漏改格式串) */
    private static final String LINE_FORMAT = "%-" + KEY_WIDTH + "s : %s%n";

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(StonePlusApplication.class, args);
        printStartupBanner(context.getEnvironment());
    }

    /**
     * 启动完成后从 Environment 读取关键配置并打印.
     * <p>
     * 分组各有用途: <b>运行 / 数据源</b>确认起没起对地方; <b>安全</b>里 AES key 的来源是排查
     * "密码解密失败"的第一线索 (见 {@link CryptoUtils}), 后面四个开关决定哪些功能在容器里
     * <b>真实存在</b> —— 关掉的开关对应的 bean 根本不会注册, 表现就是功能"莫名不可用"
     * (典型: WebShell 关闭时前端只显示 UNKNOWN 兜底文案, 与账号/主机无关).
     * <b>入口</b>给出可直接点开的地址.
     * <p>
     * 敏感值 (AES key) 只打印来源与脱敏摘要, 不打印明文.
     * <p>
     * 刻意不做的事: ① 不打印 JDK / 应用版本之外的构建信息 (Spring Boot 已报启动耗时, 重复);
     * ② 不在无关闭项时喊警告 —— 过去这里无条件打印"DEMO 模式: 鉴权已关闭", 而鉴权早已开启,
     * 属于会把人带偏的假信息 (见 CLAUDE.md). 现在只在安全项真的关闭时才告警.
     * <p>
     * package-private 便于单测直接调用 (用 MockEnvironment 即可, 不必起 Spring 上下文).
     */
    static void printStartupBanner(Environment env) {
        String profile = env.getActiveProfiles().length > 0
                ? String.join(",", env.getActiveProfiles())
                : "default";

        // 未配 address 时 Spring 绑所有网卡: Listen 行如实显示绑定面, URL 用 localhost (可点)
        String address = env.getProperty("server.address", "");
        boolean wildcard = address == null || address.isBlank()
                || "0.0.0.0".equals(address) || "::".equals(address);
        String port = env.getProperty("server.port", "8080");
        String host = wildcard ? "localhost" : address;

        // context-path 必须归一: 直接用默认值 "/" 拼 URL 会得到 "//actuator/health"
        String contextPath = normalizeContextPath(env.getProperty("server.servlet.context-path", ""));
        String base = "http://" + host + ":" + port + contextPath;

        System.out.println();
        System.out.println("=".repeat(WIDTH));
        System.out.println("  StonePlus 启动完成");
        System.out.println("=".repeat(WIDTH));

        section("运行");
        line("Profile", profile);
        line("Listen", (wildcard ? "0.0.0.0" : address) + ":" + port + (wildcard ? "  (所有网卡)" : ""));
        line("Context Path", contextPath.isEmpty() ? "/" : contextPath);

        section("数据源");
        dbUrlLine(env.getProperty("spring.datasource.url", "(未配置)"));
        line("Username", env.getProperty("spring.datasource.username", "(未配置)"));

        section("安全");
        // AES Key 的来源是排查"密码解密失败"的第一线索: env 变量与 yml 内置默认是两把不同的
        // key, 两者之间来回切会让库里已加密数据批量失效 (详见 CryptoUtils 类注释).
        // 来源描述统一走 CryptoUtils.keySourceLabel() —— 与"密码解密失败"那条日志共用同一份判断.
        line("AES Key", CryptoUtils.keySourceLabel()
                + " " + mask(env.getProperty("stone-plus.crypto.aes-key", "")));
        boolean authFilter = flag(env, "stone-plus.auth.filter-enabled", true);
        boolean rbac = flag(env, "stone-plus.auth.rbac-enabled", true);
        line("Auth Filter", state(authFilter) + "  stone-plus.auth.filter-enabled");
        line("RBAC", state(rbac) + "  stone-plus.auth.rbac-enabled");
        line("WebShell", state(flag(env, "stone-plus.terminal.enabled", false))
                + "  stone-plus.terminal.enabled");
        line("SSH Client", state(flag(env, "stone-plus.ssh.enabled", true))
                + "  stone-plus.ssh.enabled");

        section("运行时");
        line("Java", System.getProperty("java.version", "?")
                + " (" + System.getProperty("java.vendor", "?") + ")");
        line("Java Home", System.getProperty("java.home", "?"));
        line("OS / CPU", System.getProperty("os.name", "?") + " " + System.getProperty("os.arch", "?")
                + " / " + Runtime.getRuntime().availableProcessors() + " cores");
        line("Heap Max", Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB");

        section("入口");
        line("API Doc", base + "/swagger-ui.html");
        line("Health", base + "/actuator/health");

        // 只在安全项真的关闭时才告警 —— 无条件喊"鉴权已关闭"是假信息, 反而会让人放松警惕
        if (!authFilter || !rbac) {
            System.out.println("-".repeat(WIDTH));
            if (!authFilter) {
                System.out.println("  [WARN] 登录鉴权未开启 (stone-plus.auth.filter-enabled=false) — 接口对外公开");
            }
            if (!rbac) {
                System.out.println("  [WARN] 角色校验未开启 (stone-plus.auth.rbac-enabled=false) — 权限矩阵不生效");
            }
            System.out.println("         仅限本地调试, 生产必须两项都开启");
        }
        System.out.println("=".repeat(WIDTH));
        System.out.println();
    }

    /** 分组标题 (缩进 2), 与缩进 4 的键值行形成层级 */
    private static void section(String title) {
        System.out.println();
        System.out.println("  [" + title + "]");
    }

    /** 键值行 */
    private static void line(String key, String value) {
        System.out.printf(INDENT + LINE_FORMAT, key, value);
    }

    /**
     * 数据源 URL 单独处理: 带参数的 jdbc url 动辄一百多字符, 挤在一行会把整块横幅顶歪.
     * 按 {@code ?} 折成两行, 参数部分缩进到值列 —— 完整信息一点没少.
     */
    private static void dbUrlLine(String dbUrl) {
        int query = dbUrl.indexOf('?');
        if (query <= 0) {
            line("URL", dbUrl);
            return;
        }
        line("URL", dbUrl.substring(0, query));
        System.out.println(" ".repeat(VALUE_COLUMN) + dbUrl.substring(query));
    }

    /**
     * context-path 归一: 空 / {@code "/"} → {@code ""}; 其余补前导斜杠、去尾部斜杠.
     * <p>
     * 不归一的话默认值 {@code "/"} 拼出来是 {@code //actuator/health} —— 多数客户端能容错,
     * 但显示与复制都不干净.
     */
    private static String normalizeContextPath(String raw) {
        if (raw == null) {
            return "";
        }
        String path = raw.trim();
        if (path.isEmpty() || "/".equals(path)) {
            return "";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    /**
     * 读取开关值, 语义与 {@code @ConditionalOnProperty(havingValue = "true")} 对齐
     * (大小写不敏感, 只认 true / false) —— 横幅显示的"开 / 关"必须与容器里 bean
     * 到底有没有注册一致, 否则这个开关行就是在骗人.
     * <p>
     * 不做严格转换: 取值异常不该让横幅把启动带崩 (它只是启动完成的打印).
     */
    private static boolean flag(Environment env, String key, boolean defaultValue) {
        String raw = env.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    /** 开关态 (等宽, 便于纵向扫读) */
    private static String state(boolean on) {
        return on ? "ON " : "OFF";
    }

    /** 保留前 4 + 后 4 字符,中间用 *** 遮蔽,空值返回 "(empty)". */
    private static String mask(String value) {
        if (value == null || value.isEmpty()) {
            return "(empty)";
        }
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "***" + value.substring(value.length() - 4);
    }
}
