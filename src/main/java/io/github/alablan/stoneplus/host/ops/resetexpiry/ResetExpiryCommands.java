package io.github.alablan.stoneplus.host.ops.resetexpiry;

/**
 * resetExpiry 操作命令模板常量.
 * <p>
 * 集中管理 chage -d / chpasswd 命令字面量, 避免散落在 Operation / Task 内部.
 * <p>
 * 命令约定:
 * <ul>
 *   <li>ROOT: 直接执行, 无 sudo 前缀</li>
 *   <li>SUDO_NOPASS: {@code sudo} 前缀, 无需密码</li>
 *   <li>SUDO_PASS: {@code sudo -S} 前缀, 通过 exec input 参数喂密码</li>
 * </ul>
 *
 * @author Yanglf
 */
public final class ResetExpiryCommands {

    private ResetExpiryCommands() {}

    /** chage -d 命令超时 (ms) — 本地文件操作, 应远低于此 */
    public static final long CHAGE_TIMEOUT_MS = 15_000L;

    /** chpasswd 命令超时 (ms) */
    public static final long CHPASSWD_TIMEOUT_MS = 15_000L;

    // ============== Strategy 1: chage -d (主策略) ==============
    // 【LC_ALL=C 约定 · 两个位置锁的是不同的东西】
    //   ① 前置 (sudo 之前)  → 锁 sudo 自身消息 ("Sorry, try again." / "incorrect password"),
    //      这是 RemoteFailureKeywords.isSudoAuthFailure 英文关键词判定在中文主机上仍有效的前提
    //   ② 后置 (子命令之前) → 锁子命令输出, 仅在输出会被程序解析时加 (chage -l / chpasswd)
    // ROOT 模板无 sudo ⇒ ① 无意义, 只有输出被解析时加 ②

    /** ROOT 直接执行: chage -d $(date +%Y-%m-%d) <user> */
    public static final String CHAGE_D_ROOT = "chage -d $(date +%%Y-%%m-%%d) %s";

    /** SUDO_NOPASS: LC_ALL=C sudo chage -d $(date +%Y-%m-%d) <user> */
    public static final String CHAGE_D_SUDO_NOPASS = "LC_ALL=C sudo chage -d $(date +%%Y-%%m-%%d) %s";

    /** SUDO_PASS: LC_ALL=C sudo -S chage -d $(date +%Y-%m-%d) <user> (stdin 喂密码) */
    public static final String CHAGE_D_SUDO_PASS = "LC_ALL=C sudo -S chage -d $(date +%%Y-%%m-%%d) %s";

    // ============== After 回查: chage -l (成功后同一连接查询最新过期时间) ==============
    // 这条命令的 stdout 要被 ChageOutputParser 解析 ⇒ sudo 前后各锁一次 locale (①②都要)

    /** ROOT 直接执行: LC_ALL=C chage -l <user> */
    public static final String CHAGE_LIST_ROOT = "LC_ALL=C chage -l %s";

    /** SUDO_NOPASS: LC_ALL=C sudo LC_ALL=C chage -l <user> */
    public static final String CHAGE_LIST_SUDO_NOPASS = "LC_ALL=C sudo LC_ALL=C chage -l %s";

    /** SUDO_PASS: LC_ALL=C sudo -S LC_ALL=C chage -l <user> (stdin 喂密码) */
    public static final String CHAGE_LIST_SUDO_PASS = "LC_ALL=C sudo -S LC_ALL=C chage -l %s";

    // ============== Strategy 2: chpasswd 重设 (备用) ==============

    /** ROOT: echo '<user>:<pwd>' | chpasswd */
    public static final String CHPASSWD_ROOT = "echo '%s:%s' | chpasswd";

    /** SUDO_NOPASS: echo '<user>:<pwd>' | LC_ALL=C sudo LC_ALL=C chpasswd (locale 要加在 pipe 右侧那条命令上) */
    public static final String CHPASSWD_SUDO_NOPASS = "echo '%s:%s' | LC_ALL=C sudo LC_ALL=C chpasswd";

    /**
     * SUDO_PASS: LC_ALL=C sudo -S LC_ALL=C chpasswd (无 shell pipe).
     * <p>
     * 不能用 {@code echo 'user:pass' | sudo -S chpasswd} — shell pipe 会把 user:pass
     * 喂给 sudo -S 作为 sudo 密码 (而非 chpasswd 输入). 正确做法: 命令只写 {@code sudo -S chpasswd},
     * 通过 exec 的 stdin 参数多行输入: 第一行 sudo 密码, 第二行 user:pass.
     * <p>
     * 后置那份 LC_ALL=C 锁的是 chpasswd 进程内的 <b>libpam 消息</b> — 密码策略拒绝的文案
     * 由 PAM 生成, 不锁的话中文主机上 RemoteFailureKeywords.isChpasswdPolicyRejection 会失准.
     */
    public static final String CHPASSWD_SUDO_PASS = "LC_ALL=C sudo -S LC_ALL=C chpasswd";

    /**
     * 免密严格形式 ({@code sudo -n}: 需要密码时立即失败而不是尝试提示).
     * <p>
     * 仅用于「sudo 喂法翻转重试」: declared SUDO_PASS 的两行喂法失败且命中
     * {@code RemoteFailureKeywords#isChpasswdStdinMisaligned} (远端实际免密, sudo 没消费密码行) 时,
     * 用本形式 + 单行 {@code user:pass} stdin 重试一次. 常规 SUDO_NOPASS 路径仍用
     * {@link #CHPASSWD_SUDO_NOPASS} (无 -n): 既有失败分类与测试锚定在原字面量上,
     * 翻转重试只在签名命中时才走到本形式.
     */
    public static final String CHPASSWD_SUDO_NOPASS_STRICT = "LC_ALL=C sudo -n LC_ALL=C chpasswd";

    // ============== 错误判定关键词 ==============
    // 已收口到 support.RemoteFailureKeywords (sudo 认证失败 / chpasswd 策略拒绝 / 失败痕迹判定):
    // 原实现在此处与 SystemdCommands.isSudoAuthFailure、file SudoSession 内联共三份重复.
    // 该类 javadoc 记录了"为什么只留英文关键词 + 主防线为何是命令层的 LC_ALL=C".

    /**
     * 根据操作者账号类型构建 chage -d 命令.
     *
     * @param targetUsername 目标用户名
     * @param isRoot         操作者是否为 ROOT
     * @param isSudoPass     操作者是否为 SUDO_PASS (需 -S 参数)
     * @return 格式化后的命令字符串
     */
    public static String buildChageCommand(String targetUsername, boolean isRoot, boolean isSudoPass) {
        String template;
        if (isRoot) {
            template = CHAGE_D_ROOT;
        } else if (isSudoPass) {
            template = CHAGE_D_SUDO_PASS;
        } else {
            template = CHAGE_D_SUDO_NOPASS;
        }
        return String.format(template, targetUsername);
    }

    /**
     * 根据操作者账号类型构建 chage -l 查询命令 (sudo 前缀与 chage -d 一致,
     * 保证查询与写操作的执行上下文权限相同).
     * <p>
     * <b>为什么带 {@code LC_ALL=C}</b>: 这条命令的 stdout 要被 {@code ChageOutputParser}
     * 解析, 而 chage 输出的是<b>本地化自然语言</b> — 主机 LANG=zh_CN.UTF-8 时标签变
     * 「密码过期时间」、never 变「从不」、日期变「7月 10, 2026」, 冒号还是全角.
     * 解析器已兼容中文 (兜底), 这里锁 locale 是<b>根治</b>. {@code chage -d} 不加 —
     * 写命令的 stdout 不参与解析 (只看退出码).
     * <p>
     * 前缀位置一律贴在 <b>chage 之前</b>: ROOT 路径经远端登录 shell 解析
     * (POSIX 赋值语法, bash/dash/zsh 均支持); sudo 路径由 sudo 解析 {@code VAR=value}
     * 并显式传给子命令 (不受 sudoers env_reset 影响, 且 chage 仍是 sudo 的直接目标
     * 命令, 兼容 Cmnd_Alias 白名单).
     *
     * @param targetUsername 目标用户名
     * @param isRoot         操作者是否为 ROOT
     * @param isSudoPass     操作者是否为 SUDO_PASS (需 -S 参数)
     * @return 格式化后的命令字符串
     */
    public static String buildChageListCommand(String targetUsername, boolean isRoot, boolean isSudoPass) {
        String template;
        if (isRoot) {
            template = CHAGE_LIST_ROOT;
        } else if (isSudoPass) {
            template = CHAGE_LIST_SUDO_PASS;
        } else {
            template = CHAGE_LIST_SUDO_NOPASS;
        }
        return String.format(template, targetUsername);
    }

    /**
     * 根据操作者账号类型构建 chpasswd 命令.
     *
     * @param targetUsername 目标用户名
     * @param targetPassword 目标账号密码 (重设为自身, 不改密码)
     * @param isRoot         操作者是否为 ROOT
     * @param isSudoPass     操作者是否为 SUDO_PASS
     * @return 格式化后的命令字符串
     */
    public static String buildChpasswdCommand(String targetUsername, String targetPassword,
                                              boolean isRoot, boolean isSudoPass) {
        if (isSudoPass) {
            // SUDO_PASS: 命令不含 user:pass (通过 stdin 多行输入传递, 见 buildSudoPassChpasswdInput)
            return CHPASSWD_SUDO_PASS;
        }
        String template = isRoot ? CHPASSWD_ROOT : CHPASSWD_SUDO_NOPASS;
        return String.format(template, targetUsername, targetPassword);
    }

    /**
     * 构建 SUDO_PASS 场景下 chpasswd 的 stdin 多行输入.
     * <p>
     * sudo -S 从 stdin 读取第一行作为 sudo 密码; 认证通过后, chpasswd 从 stdin
     * 读取第二行 "user:pass" 作为输入. 两行通过 exec 的 input 参数一次性送入.
     *
     * @param sudoPassword   操作者的 sudo 密码
     * @param targetUsername 目标用户名
     * @param targetPassword 目标账号密码
     * @return 多行 stdin 输入: "sudoPass\nuser:pass\n"
     */
    public static String buildSudoPassChpasswdInput(String sudoPassword, String targetUsername,
                                                    String targetPassword) {
        return sudoPassword + "\n" + targetUsername + ":" + targetPassword + "\n";
    }

    /**
     * 构建单行 chpasswd stdin ({@code user:pass\n}) — 供喂法翻转① (免密重试) 使用,
     * 与 {@link #buildSudoPassChpasswdInput} 的第二行同构.
     */
    public static String buildStdinChpasswdInput(String targetUsername, String targetPassword) {
        return targetUsername + ":" + targetPassword + "\n";
    }
}
