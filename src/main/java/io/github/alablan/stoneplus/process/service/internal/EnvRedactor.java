package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvVar;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * 环境变量解析 + key 名单脱敏 (processDetailCollect 专用).
 * <p>
 * 用户定稿 (2026-11-28): environ <strong>落库</strong>, 只对名单 key 打码 —
 * 与 terminal/redact 的 CommandRedactor (按文本模式抹密码) 策略不同但取舍哲学同源:
 * <b>误脱敏 (把无害值打成 ******) 代价小, 漏脱敏 (明文密码进库) 代价大</b> —
 * 名单宁滥勿缺, 拿不准按脱敏处理. 唯一反向例外: 固定名系统变量的精确豁免
 * ({@link #BENIGN_EXACT_KEYS}) — 它们的误脱敏代价是丢诊断线索而非多打个码.
 * <p>
 * 三级展示策略:
 * <ol>
 *     <li>key 全量列出 (诊断价值最大的就是 key 清单本身)</li>
 *     <li>命中敏感名单的 key → value 打码为 {@value #MASK} (不泄露长度)</li>
 *     <li>其余明值展示, 超 {@value #MAX_VALUE_LENGTH} 字符截断</li>
 * </ol>
 * <p>
 * 双保险丝 (不赌 DB 类型上限, V34 task.config_json 溢出前科):
 * <ul>
 *     <li>层 1 (本类): 单 value 截断 {@value #MAX_VALUE_LENGTH} 字符 + env 值总量
 *     超过 {@value #MAX_TOTAL_CHARS} 字符停止收纳并置 truncated</li>
 *     <li>层 2 (Service 落库前): 序列化后整 JSON 超 256KB → 从尾部丢弃 env 条目重序列化
 *     (UTF-8 多字节放大的最后防线)</li>
 * </ul>
 *
 * @author Yanglf
 */
public final class EnvRedactor {

    /** 脱敏占位符 — 长度刻意与常见密码量级接近, 不泄露密码长度信息 (与 CommandRedactor.MASK 同哲学) */
    public static final String MASK = "******";

    /** 单个 value 截断上限 (字符) */
    public static final int MAX_VALUE_LENGTH = 2048;

    /** env 值总量收纳上限 (字符, 层 1 保险丝) */
    public static final int MAX_TOTAL_CHARS = 200_000;

    /**
     * 敏感 key 名单 — key 大写化后 <strong>包含</strong>任一片段即命中.
     * <p>
     * 已知误伤分两类: {@code KEY} 命中 {@code MONITORING_KEY} / {@code URL} 命中
     * 无凭据的回调地址 — 评审定稿保留, 误伤成本只是打码; 但其中固定名系统变量的
     * 误伤由 {@link #BENIGN_EXACT_KEYS} 豁免 (见该注释的代价分析). 漏杀反例: URL 型变量
     * (jdbc:mysql://user:pass@host) 凭据内嵌, 不在名单 = 明文进库.
     */
    static final List<String> SENSITIVE_KEY_PATTERNS = List.of(
            "PASS", "PASSWORD", "PWD", "SECRET", "TOKEN", "KEY", "CREDENTIAL", "CRED",
            "CERT", "PRIVATE", "AUTH", "APIKEY", "API_KEY", "ACCESS_KEY", "SIGN",
            "URL", "DSN", "CONN");

    /**
     * 已知良性精确 key 豁免 — 名单子串匹配打不死的固定误伤, 精确相等 (大小写敏感) 放行.
     * <p>
     * 全部是系统固定注入名的变量, value 为目录路径 / 连接元数据, 结构上不含凭据,
     * 且恰是「进程从哪启动 / 被谁拉起」的核心诊断线索 — 对这几个变量, 误脱敏的代价
     * 是 <b>丢诊断能力</b> 而非"多打了个码", 与一般哲学反向, 故精确豁免:
     * <ul>
     *     <li>{@code PWD} — 启动时工作目录, 对照 deployPath; 撞 {@code PWD} 片段 (本意抓 MYSQL_PWD)</li>
     *     <li>{@code OLDPWD} — shell 上一个工作目录, 同族误伤</li>
     *     <li>{@code SSH_CONNECTION} — sshd 注入的连接四元组, 判断"人工 SSH 拉起 vs 守护进程";
     *     撞 {@code CONN} 片段</li>
     *     <li>{@code SSH_AUTH_SOCK} — ssh-agent 本地 socket 路径; 撞 {@code AUTH} 片段</li>
     * </ul>
     * <b>大小写敏感是刻意的</b>: 只豁免系统规范拼写, 小写 {@code pwd} 这类同名变体
     * (可能被人塞了密) 继续走敏感名单 — 豁免范围收紧到"拿得准"的那几个.
     */
    static final List<String> BENIGN_EXACT_KEYS = List.of(
            "PWD", "OLDPWD", "SSH_CONNECTION", "SSH_AUTH_SOCK");

    private EnvRedactor() {
        // 静态工具类
    }

    /** key 是否命中敏感名单 (精确豁免先行 → 大写化包含匹配, null 安全) */
    public static boolean isSensitive(String key) {
        if (key == null || key.isEmpty()) return false;
        if (BENIGN_EXACT_KEYS.contains(key)) return false;
        String upper = key.toUpperCase();
        for (String pattern : SENSITIVE_KEY_PATTERNS) {
            if (upper.contains(pattern)) return true;
        }
        return false;
    }

    /**
     * 解析 environ 原始输出并脱敏.
     * <p>
     * 输入 = {@code cat /proc/<pid>/environ | tr '\0' '\n'} 的 stdout: 每行一条
     * {@code KEY=VALUE}, 按第一个 {@code =} 切分 (value 本身可含 {@code =}).
     * <p>
     * 已知边界: value 内含换行 (多行 JAVA_OPTS / PEM) 会被 tr 拆成多行 — 只有带
     * {@code =} 的首段被认作该条目, 后续段无 {@code =} 被跳过, 尾部内容丢失
     * (仅展示, 可接受). 无权限读 environ (非属主) → stdout 空 → 空列表.
     *
     * @param raw stdout 原文 (可为 null/空 → 空块)
     * @return 环境变量块 (key 升序, TreeMap 保证输出稳定可测; 条目数上限同总量保险丝)
     */
    public static EnvBlock redact(String raw) {
        if (raw == null || raw.isBlank()) {
            return new EnvBlock(0, false, List.of());
        }
        TreeMap<String, EnvVar> sorted = new TreeMap<>();
        int totalChars = 0;
        boolean truncated = false;
        for (String line : raw.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;  // 无 '=' 或空 key → 非 K=V 形态, 跳过 (含多行 value 的尾段)
            String key = line.substring(0, eq);
            String value = line.substring(eq + 1);
            if (key.isBlank()) continue;

            if (isSensitive(key)) {
                sorted.put(key, new EnvVar(key, MASK, true, false));
                continue;  // 打码值不计入总量保险丝 (恒 6 字符)
            }
            boolean valueTruncated = false;
            if (value.length() > MAX_VALUE_LENGTH) {
                value = value.substring(0, MAX_VALUE_LENGTH);
                valueTruncated = true;
                truncated = true;
            }
            if (totalChars + value.length() > MAX_TOTAL_CHARS) {
                truncated = true;
                break;  // 层 1 总量保险丝: 停止收纳 (count 仍反映已收纳数, 截断标记提示不全)
            }
            totalChars += value.length();
            sorted.put(key, new EnvVar(key, value, false, valueTruncated));
        }
        return new EnvBlock(sorted.size(), truncated, List.copyOf(sorted.values()));
    }
}
