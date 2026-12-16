package io.github.alablan.stoneplus.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * AES 密钥启动期校验 —— 缺密钥 / 密钥不合法时<b>直接拒绝启动</b>.
 * <p>
 * <b>为什么要在启动期就炸, 而不是等第一次加解密</b>:
 * 主机密码是 AES-128-CBC 加密后落库的. 密钥缺失时, 后端本来能正常起来、页面能打开、
 * 直到有人第一次新增主机账号才抛 {@code IllegalStateException: AES encrypt failed} ——
 * 那个报错既不指向"没配密钥", 又出现在业务操作里, 排查成本极高. 更糟的是: 用户可能先在
 * 界面上建了两台主机账号才撞上错误, 此时已落库了一堆"用错密钥加密"的密文.
 * <p>
 * 改成启动期 fail-fast 后, 缺密钥的实例<b>根本起不来</b>, 运维在启动日志里就能看到明确
 * 的原因与修法, 不会带着一把错密钥跑进生产.
 * <p>
 * <b>为什么用 {@link EnvironmentPostProcessor} 而不是 {@code @PostConstruct}</b>:
 * {@code @PostConstruct} 跑在 context refresh 期, 那时 {@code dataSource} bean 可能已经
 * 先创建 —— 数据库连不上时用户看到的是"连不上库", 而不是"你没配 AES 密钥", 真正的原因
 * 被盖住了. {@code EnvironmentPostProcessor} 在<b>任何 bean 创建之前</b>执行, 所以密钥
 * 问题一定是第一个报出来的, 不会被别处的配置错误遮住.
 * <p>
 * <b>校验规则</b>:
 * <ol>
 *   <li>非空 —— 空值等于没配 (application.yml 里是 {@code ${STONE_PLUS_AES_KEY:}});</li>
 *   <li>长度 32 个十六进制字符 (16 字节) —— AES-128 的 key 长度硬约束, 也是
 *       {@code openssl rand -hex 16} 的输出长度;</li>
 *   <li>全部是十六进制字符 —— 非法字符会让 hex 解析算出错位的字节, 表现为"能启动但解不开
 *       密文", 同样是启动期就该拦下的错.</li>
 * </ol>
 * <p>
 * <b>dev / test profile 不受影响</b>: {@code application-dev.yml} 与
 * {@code application-test.yml} 各自带了一个本地默认密钥, 取到的值非空且合法,
 * 本校验自然放行. 只有"没配密钥的生产部署"会被拦下 —— 这正是目的.
 * <p>
 * <b>⚠️ 换密钥 = 存量密码全部作废</b>: 加密用的是 AES-128-CBC 且 IV 固定取自 key,
 * 换 key 会让 key 与 IV 同时错位, 库里所有 {@code host_account.password} 密文立刻全部
 * 解不开. 本校验只管"有没有配、配得对不对", 不管"配的是不是历史那把" —— 后者只能靠
 * 部署方自己保证 (换密钥须走"旧 key 全量解密 → 换 → 重新加密"的迁移), 详见
 * {@link io.github.alablan.stoneplus.common.util.CryptoUtils} 类注释.
 *
 * @author Yanglf
 * @see io.github.alablan.stoneplus.common.util.CryptoUtils
 */
public class CryptoKeyValidator implements EnvironmentPostProcessor, Ordered {

    /** AES-128 key 字节数 */
    private static final int KEY_BYTES = 16;

    /** AES-128 key 的十六进制字符数 (openssl rand -hex 16 的输出长度) */
    private static final int KEY_HEX_LENGTH = KEY_BYTES * 2;

    /** 注入密钥的环境变量名 (与 application.yml 的占位符同源) */
    static final String KEY_ENV_VAR = "STONE_PLUS_AES_KEY";

    /** 密钥配置项 (与 {@code stone-plus.crypto.aes-key} 同源) */
    static final String KEY_PROPERTY = "stone-plus.crypto.aes-key";

    /**
     * 排在 {@code ConfigDataEnvironmentPostProcessor} 之后 —— 必须等
     * {@code application-{profile}.yml} 加载完, 才拿得到 dev/test profile 的内置默认密钥.
     * <p>
     * {@code ConfigDataEnvironmentPostProcessor} 的 order 是
     * {@code HIGHEST_PRECEDENCE + 10}, 这里取 {@code + 11}.
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 11;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String raw = environment.getProperty(KEY_PROPERTY);
        if (raw == null) {
            // 配置项整体缺失 (不是"配了空值") —— 同样按未配置处理
            throw fail("AES 密钥未配置, 后端拒绝启动。"
                    + "主机密码以 AES-128-CBC 加密落库, 缺密钥等同于把密码明文写进库。 "
                    + "请设置环境变量 " + KEY_ENV_VAR + " (16 字节 hex, 32 个十六进制字符), "
                    + "例如: export " + KEY_ENV_VAR + "=$(openssl rand -hex 16)。"
                    + ROTATION_WARNING);
        }
        // application.yml 里写的是 ${STONE_PLUS_AES_KEY:} 占位符, 此处解一次占位符
        // 才能拿到真实值 (未注入时解出来是空串)
        validate(environment.resolvePlaceholders(raw));
    }

    /**
     * 校验密钥, 不合法直接抛出.
     * <p>
     * public 便于单测直接调用 (不必起 Spring 上下文, 也不必与本类同包).
     *
     * @throws IllegalStateException 密钥缺失 / 长度不对 / 含非 hex 字符
     */
    public static void validate(String key) {
        if (key == null || key.isBlank()) {
            throw fail("AES 密钥未配置, 后端拒绝启动。"
                    + "主机密码以 AES-128-CBC 加密落库, 缺密钥等同于把密码明文写进库。 "
                    + "请设置环境变量 " + KEY_ENV_VAR + " (16 字节 hex, 32 个十六进制字符), "
                    + "例如: export " + KEY_ENV_VAR + "=$(openssl rand -hex 16)。"
                    + ROTATION_WARNING);
        }

        String trimmed = key.trim();
        if (trimmed.length() != KEY_HEX_LENGTH) {
            throw fail("AES 密钥长度非法, 后端拒绝启动: 期望 " + KEY_HEX_LENGTH
                    + " 个十六进制字符 (16 字节), 实际 " + trimmed.length() + " 个。"
                    + "生成方式: export " + KEY_ENV_VAR + "=$(openssl rand -hex 16)。"
                    + ROTATION_WARNING);
        }

        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.digit(trimmed.charAt(i), 16) < 0) {
                throw fail("AES 密钥含非十六进制字符, 后端拒绝启动: 第 " + (i + 1) + " 个字符 '"
                        + trimmed.charAt(i) + "' 非法。"
                        + "生成方式: export " + KEY_ENV_VAR + "=$(openssl rand -hex 16)。"
                        + ROTATION_WARNING);
            }
        }
    }

    /** 换密钥的后果提醒 —— 每条报错都要带上, 因为这是最贵的一个坑 */
    private static final String ROTATION_WARNING =
            "该密钥一旦用于加密存量数据就不可更改 (IV 固定取自 key), 换密钥 = 存量密码全部作废。";

    /**
     * 构造异常并先打醒目横幅.
     * <p>
     * 本校验发生在日志系统初始化之前 (logger 尚未配置好, 输出可能被吞), 用
     * {@code System.err} 保证第一眼可见.
     */
    private static IllegalStateException fail(String message) {
        printBanner(message);
        return new IllegalStateException(message);
    }

    /** 打印醒目提示 —— 让用户第一眼看到, 而不是翻完整堆栈 */
    private static void printBanner(String message) {
        System.err.println();
        System.err.println("================================================================");
        System.err.println("  StonePlus 启动失败: AES 密钥校验未通过");
        System.err.println("================================================================");
        System.err.println("  " + message);
        System.err.println();
        System.err.flush();
    }
}
