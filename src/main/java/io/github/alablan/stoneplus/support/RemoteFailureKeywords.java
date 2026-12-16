package io.github.alablan.stoneplus.support;

import java.util.List;
import java.util.Locale;

/**
 * 远端命令 stderr 的失败关键词判定 (跨包共享, 单一真相源).
 * <p>
 * 集中三类语义, <b>各保留独立入口而不是合并成"一个失败判定"</b> —— 它们的调用方语义不同:
 * <ul>
 *   <li>{@link #isSudoAuthFailure(String)} — 登录已成功但 sudo 认证失败 (密码错 / 要求其它认证方式).
 *       原实现散落 <b>3 份</b> ({@code ResetExpiryCommands} / {@code SystemdCommands} /
 *       {@code file.elevated.SudoSession} 内联), 其中一份注释还写着"与另一份保持一致" —— 典型漂移前兆.
 *       调用方语义: 不再浪费降级链 (密码错时换策略一样失败), 直接归 AUTH_FAIL / 30_126</li>
 *   <li>{@link #isNotInSudoers(String)} / {@link #isRequireTty(String)} / {@link #isPasswordRequired(String)}
 *       — sudo 的其它三类拒绝消息, 原先内联在 file 的 {@code SudoSession} 中. 三者同样是
 *       <b>sudo 自身消息</b>, 同样随 locale 本地化. 区分的价值在于把用户引向正确的自救方向:
 *       「密码错」改密码 / 「不在 sudoers」「要求密码」改账号类型登记 / 「requiretty」是远端 sudoers 配置问题</li>
 *   <li>{@link #isChpasswdPolicyRejection(String)} — chpasswd 被<b>主机侧密码策略</b>拒绝.
 *       用于失败<b>文案分派</b>: 必须点明"主机 PAM 策略比平台下限更严", 否则用户会拿着平台侧
 *       已通过的密码反复重试同一个值</li>
 *   <li>{@link #isChpasswdFailure(String)} — chpasswd 报出失败痕迹 (策略拒绝词汇 + 通用 failure).
 *       用于"exit 0 但 stderr 说明其实没成"的兜底判定, 是前者的超集</li>
 *   <li>{@link #isChpasswdStdinMisaligned(String)} — chpasswd 把「sudo 密码行」当成了输入行
 *       (sudo 没消费 stdin 首行). 这是「登记 SUDO_PASS 但远端实际免密」的铁证,
 *       供 changePassword / resetExpiry 的 sudo 喂法翻转重试用</li>
 * </ul>
 *
 * <h2>为什么只有英文关键词 (刻意不做多语言穷举)</h2>
 * 这些文案来自 sudo / libpam, 会随远端 locale 本地化 —— 中文主机上 sudo 说的是"抱歉, 请重试",
 * libpwquality 说的是中文的密码策略提示, 本类的英文词一个都不命中.
 * <p>
 * <b>主防线不在这里, 而在命令层的 {@code LC_ALL=C} 前缀</b>: 所有 sudo 模板前置一份 (锁 sudo
 * <em>自身</em>消息), 输出会被解析的子命令再在命令名前补一份 (锁子命令输出). 各 Commands 类的
 * javadoc 记录了这个约定.
 * <p>
 * 本类刻意<b>不</b>写死中文译文: 译文随 sudo / PAM 版本与发行版漂移, 写死等于赌文案, 也覆盖不了
 * 第三种语言. 且判定失准的后果被限制在"失败分类 / 提示文案偏差" —— 成败结论由 exit code +
 * 证据链 (shadow 指纹比对 / chage 回查) 决定, 不依赖本类.
 *
 * @author Yanglf
 */
public final class RemoteFailureKeywords {

    private RemoteFailureKeywords() {
        // utility class
    }

    /** sudo 认证失败 (登录已成功): 密码错 / 重试提示. 比较时大小写不敏感. */
    private static final List<String> SUDO_AUTH_FAILURES = List.of(
            "incorrect password",
            "sorry, try again");

    /**
     * chpasswd 被主机密码策略拒绝的 stderr 关键词 (跨发行版多类文案).
     * <p>
     * 命中 ⇒ 文案要说清"主机侧 PAM 策略更严", 而不是落到通用"命令失败".
     */
    private static final List<String> CHPASSWD_POLICY_REJECTIONS = List.of(
            "bad password",                             // pam_pwquality / pam_cracklib: "BAD PASSWORD: ..."
            "pam_chauthtok() failed",                   // PAM 栈整体失败
            "authentication token manipulation error",
            "password unchanged");                      // 某些实现允许"不改"时给出

    /** sudo 未授予提权权限 (sudoers 明确拒绝) */
    private static final List<String> NOT_IN_SUDOERS = List.of(
            "not in the sudoers",
            "may not run sudo");

    /** sudoers 配置了 requiretty — 非交互通道拿不到 tty */
    private static final List<String> REQUIRE_TTY = List.of(
            "must have a tty",
            "no tty present");

    /**
     * "远端要求输入密码, 但命令是按免密发的" ({@code sudo -n}).
     * <p>
     * 语义<b>不是</b>"密码不对", 而是"账号类型登记错了" — 调用方文案要指向核对账号类型,
     * 而不是让用户去改密码 (改一百遍也没用).
     */
    private static final List<String> PASSWORD_REQUIRED = List.of("a password is required");

    /** 通用失败痕迹 (仅 {@link #isChpasswdFailure(String)} 使用, 比策略拒绝更宽) */
    private static final String GENERIC_FAILURE = "failure";

    /**
     * chpasswd 把「sudo 密码行」当成了输入行 —— stdin 首行没有被 sudo 消费.
     * <p>
     * 机制: declared 是 SUDO_PASS (两行喂法: sudo 密码行 + user:pass 行) 时, 若远端 sudo 对
     * chpasswd <b>实际免密</b> (sudoers NOPASSWD: 账号级或单命令白名单皆可), sudo 不提示也不读
     * stdin, 两行原样落给 chpasswd —— 首行 (sudo 密码, 无冒号) 被当账号行解析, 报
     * {@code line 1: missing new password} 后 {@code changes ignored} 整体放弃 (shadow 未写入).
     * <p>
     * 这是「登记类型与远端实际不符」的铁证: sudo 密码行不可能自带冒号, user:pass 行不可能没有
     * (PasswordPolicy 禁冒号 + 新密码非空已在前置校验保证). 触发方据此把喂法翻转成
     * 「免密 + 单行 user:pass」重试一次.
     * <p>
     * 文案稳定性: SUDO_PASS 模板后置 {@code LC_ALL=C} 已把 chpasswd 自身消息锁成英文.
     */
    private static final List<String> CHPASSWD_STDIN_MISALIGNED = List.of(
            "missing new password");

    /**
     * stderr 是否表示 sudo 认证失败.
     * <p>
     * 语义: SSH 登录本身已成功, 出现此错说明该账号的 sudo 密码与登录密码不一致,
     * 或 sudoers 要求了其它认证方式 (如 OTP). 调用方据此<b>不再</b>浪费降级链/重试.
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中认证失败关键词
     */
    public static boolean isSudoAuthFailure(String stderr) {
        return containsAny(stderr, SUDO_AUTH_FAILURES);
    }

    /**
     * stderr 是否表示 sudoers 未授予该账号提权权限 (与"密码错"区分: 改密码无用).
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中"不在 sudoers"关键词
     */
    public static boolean isNotInSudoers(String stderr) {
        return containsAny(stderr, NOT_IN_SUDOERS);
    }

    /**
     * stderr 是否表示远端 sudoers 配了 {@code requiretty} (非交互通道无法提权).
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中 requiretty 关键词
     */
    public static boolean isRequireTty(String stderr) {
        return containsAny(stderr, REQUIRE_TTY);
    }

    /**
     * stderr 是否表示"远端要求密码, 但命令按免密发出" — 即账号类型登记与远端实际不符.
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中"需要密码"关键词
     */
    public static boolean isPasswordRequired(String stderr) {
        return containsAny(stderr, PASSWORD_REQUIRED);
    }

    /**
     * stderr 是否表示"新密码被主机密码策略拒绝" (而不是命令本身出错).
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中策略拒绝关键词
     */
    public static boolean isChpasswdPolicyRejection(String stderr) {
        return containsAny(stderr, CHPASSWD_POLICY_REJECTIONS);
    }

    /**
     * stderr 是否留下 chpasswd 失败痕迹 —— 策略拒绝词汇 + 通用 {@code failure}.
     * <p>
     * 用于 chpasswd <b>退出码为 0</b> 但 stderr 有话说的兜底场景: 此时不再当作成功,
     * 交由调用方走失败分支 (宁可保守判失败, 也不要"密码没改成却报成功").
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中任意失败痕迹
     */
    public static boolean isChpasswdFailure(String stderr) {
        return isChpasswdPolicyRejection(stderr) || containsAny(stderr, List.of(GENERIC_FAILURE));
    }

    /**
     * stderr 是否表示「sudo 没有消费 stdin 密码行, chpasswd 把它当成了输入行」.
     * <p>
     * 机制与触发场景见 {@link #CHPASSWD_STDIN_MISALIGNED}. 与
     * {@link #isSudoAuthFailure(String)} 互斥: sudo 认证失败时 chpasswd 根本不会执行.
     *
     * @param stderr 远端命令的 stderr (可为 null)
     * @return 命中 stdin 错位签名
     */
    public static boolean isChpasswdStdinMisaligned(String stderr) {
        return containsAny(stderr, CHPASSWD_STDIN_MISALIGNED);
    }

    /** 大小写不敏感的多关键词包含判定 (null / 空串直接 false) */
    private static boolean containsAny(String stderr, List<String> keywords) {
        if (stderr == null || stderr.isEmpty()) {
            return false;
        }
        // Locale.ROOT: 关键词全为 ASCII, 用根 locale 避免土耳其语 "I" 之类的区域差异
        String lower = stderr.toLowerCase(Locale.ROOT);
        for (String keyword : keywords) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }
}
