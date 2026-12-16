package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryCommands;

/**
 * changePassword 命令字面量 + stdin 构建 + 输出解析 (SPEC_CHANGE_PASSWORD §1.1 / §1.2).
 *
 * <h2>为什么命令串里永远没有密码</h2>
 * 与 resetexpiry 的 chpasswd 备用策略 ({@code echo 'user:pass' | chpasswd}) 不同, 本 op
 * <b>一律</b>把 {@code user:密码} 从 exec 的 stdin 喂进去, 命令串固定为三个字面量:
 * <pre>
 * ROOT        chpasswd
 * SUDO_NOPASS sudo chpasswd
 * SUDO_PASS   sudo -S chpasswd      (stdin: 第一行 sudo 密码, 第二行 user:新密码)
 * </pre>
 * 收益是结构性的: {@code commandLog} 从根上不可能出现密码 —— 不依赖任何正则脱敏.
 * (命令日志由 {@code LoggingSshConnection} 采集, 它<b>记录 command 但不记录 stdin</b>,
 * 这一点是 SPEC §0.3 已核实的代码事实.)
 * <p>
 * 前提: 新密码不含 {@code :} 与换行 (见 {@link PasswordPolicy}), 否则 stdin 行协议会被
 * 截断或错位.
 *
 * <h2>指纹命令为什么在远端管道内脱敏</h2>
 * {@code getent shadow <user>} 的 raw 输出是完整的密码哈希 —— 可离线爆破, 等价于密码本体,
 * <b>绝不能落进 commandLog</b>. 因此截取字段与哈希在远端一步完成, 只有 16 位指纹过网:
 * <pre>
 * getent shadow 'u' | cut -d: -f2 | sha256sum | cut -c1-16
 * </pre>
 * 选 {@code sha256sum} 而非 {@code md5sum}: 加固基线 (FIPS) 常禁 md5, 而这里只做"变没变"
 * 的变更检测, 与加密强度无关, 用 sha256 零评审成本.
 *
 * <h2>反向依赖说明</h2>
 * {@code chage -l} 回查命令与 sudo 认证失败关键词直接复用
 * {@link ResetExpiryCommands} —— 同一台机器上同一件事只有一个正确写法, 两份字面量必然漂移.
 *
 * @author Yanglf
 */
public final class ChangePasswordCommands {

    private ChangePasswordCommands() {
    }

    /** chpasswd 命令超时 (ms) — 本地文件写入, 应远低于此 */
    public static final long CHPASSWD_TIMEOUT_MS = 15_000L;

    /** 指纹 / chage -l 回查命令超时 (ms) */
    public static final long PROBE_TIMEOUT_MS = ResetExpiryCommands.CHAGE_TIMEOUT_MS;

    // ============== 写: chpasswd (三型前缀, 命令串不含密码) ==============
    // 【LC_ALL=C 约定 · 两个位置锁不同的东西】前置锁 sudo 自身消息 (RemoteFailureKeywords
    // 的英文关键词判定依赖它), 后置锁 chpasswd 进程内的 libpam 消息 (密码策略拒绝文案).

    /** ROOT 直接执行 (无 sudo ⇒ 无需锁 locale) */
    public static final String CHPASSWD_ROOT = "chpasswd";
    /** SUDO_NOPASS */
    public static final String CHPASSWD_SUDO_NOPASS = "LC_ALL=C sudo LC_ALL=C chpasswd";
    /** SUDO_PASS — stdin 第一行是 sudo 密码 (同 resetexpiry 的两行喂法) */
    public static final String CHPASSWD_SUDO_PASS = "LC_ALL=C sudo -S LC_ALL=C chpasswd";

    // ============== 日志表 strategy 列取值 (单一真相源) ==============

    /**
     * {@code change_password_log.strategy} 的主机侧取值.
     * <p>
     * 放在这里的理由: 写方 ({@code ChangePasswordTask} 的 resultData) 与兜底方
     * ({@code ChangePasswordLogServiceImpl}) 用的必须是同一个字符串. 此前两处各写一份字面量,
     * 而 Service 的注释把它指到了本类 —— 本类当时并没有这个常量, 注释是错的.
     * 收敛到这里后, 注释与代码同时成立, 改动也只有一处.
     */
    public static final String STRATEGY_CHPASSWD = "CHPASSWD";

    // ============== 读: shadow 指纹 (远端管道内脱敏) ==============

    /**
     * 指纹管道 — {@code %s} 为目标用户名 (调用方走 {@link ShellQuote#quote} 后填入).
     * <p>
     * {@code getent shadow <user>} 带 key 只返回该用户一行, {@code cut -d: -f2} 只取该行哈希字段 ⇒
     * <b>指纹按目标用户行隔离</b>: 同主机同批 A 成功 B 失败时, A 的写入只动 A 的行, B 的前后
     * 指纹不变, 不会被误判成功. 严禁改成整文件哈希 ({@code sha256sum /etc/shadow} 会互相污染,
     * A 一改 B 全部"指纹变化"假成功).
     */
    private static final String FINGERPRINT_PIPELINE =
            "getent shadow %s | cut -d: -f2 | sha256sum | cut -c1-16";

    /**
     * 指纹前缀 (三型 sudo).
     * <p>
     * sudo 模板前置 {@code LC_ALL=C}: 指纹本身是机器值 (16 位 hex, 与 locale 无关), 锁的是
     * <b>sudo 自身消息</b> —— 指纹读取失败时调用方要靠英文关键词区分"sudo 密码错"与"命令失败".
     */
    private static final String FP_PREFIX_ROOT = "";
    private static final String FP_PREFIX_SUDO_NOPASS = "LC_ALL=C sudo ";
    private static final String FP_PREFIX_SUDO_PASS = "LC_ALL=C sudo -S ";

    /**
     * {@code sha256sum} 对<b>空输入</b>的固定输出前 16 位.
     * <p>
     * 陷阱: 管道退出码取自最后一个命令 ({@code cut}), 所以 {@code getent} 失败时整条命令
     * <b>仍然 exit 0</b>, 且 {@code sha256sum} 会给出这个"空输入的哈希" —— 前后两次都一样,
     * 会被误读成"指纹未变化" (STATE_UNKNOWN). 识别它并按"指纹不可得"处理, 语义才诚实.
     */
    public static final String EMPTY_INPUT_FINGERPRINT = "e3b0c44298fc1c14";

    /** 指纹长度 (sha256 hex 前 16 位) */
    private static final int FINGERPRINT_LENGTH = 16;

    // ============== 构建 ==============

    /**
     * 按执行账号类型构建 chpasswd 命令 (三型前缀).
     *
     * @param executorType 执行账号类型 (null 按 NORMAL 之外的保守分支 → sudo 免密前缀, 与 resetexpiry 同口径)
     */
    public static String buildChpasswdCommand(AccountType executorType) {
        if (executorType == AccountType.ROOT) {
            return CHPASSWD_ROOT;
        }
        if (executorType == AccountType.SUDO_PASS) {
            return CHPASSWD_SUDO_PASS;
        }
        return CHPASSWD_SUDO_NOPASS;
    }

    /**
     * 构建 chpasswd 的 stdin (非 SUDO_PASS).
     * <p>
     * 格式 {@code user:新密码\n} —— 这正是 {@link PasswordPolicy} 禁止密码含 {@code :} 与换行
     * 的原因: 冒号会让"用户名/密码"的边界错位, 换行会截断这一行.
     */
    public static String buildChpasswdInput(String targetUsername, String newPassword) {
        return targetUsername + ":" + newPassword + "\n";
    }

    /**
     * 构建 SUDO_PASS 场景的 stdin: 第一行 sudo 密码, 第二行 {@code user:新密码}.
     * <p>
     * {@code sudo -S} 从 stdin 读第一行做认证, 认证通过后 chpasswd 继续读余下的行作为输入 ——
     * 两行一次送入. 与 {@link ResetExpiryCommands#buildSudoPassChpasswdInput} 同一喂法 (先例).
     */
    public static String buildSudoPassChpasswdInput(String sudoPassword, String targetUsername,
                                                   String newPassword) {
        return sudoPassword + "\n" + targetUsername + ":" + newPassword + "\n";
    }

    /** 单行 sudo 密码输入 (指纹 / chage -l 这类只读命令用). */
    public static String buildSudoInput(String sudoPassword) {
        return sudoPassword + "\n";
    }

    /**
     * 构建 shadow 指纹命令 (读取指定用户那一行的哈希字段并取 16 位摘要).
     *
     * @param targetUsername 目标用户名 (内部走 {@link ShellQuote#quote}, 不允许注入)
     * @param executorType   执行账号类型 (决定 sudo 前缀)
     */
    public static String buildShadowFingerprintCommand(String targetUsername, AccountType executorType) {
        String prefix;
        if (executorType == AccountType.ROOT) {
            prefix = FP_PREFIX_ROOT;
        } else if (executorType == AccountType.SUDO_PASS) {
            prefix = FP_PREFIX_SUDO_PASS;
        } else {
            prefix = FP_PREFIX_SUDO_NOPASS;
        }
        return prefix + String.format(FINGERPRINT_PIPELINE, ShellQuote.quote(targetUsername));
    }

    /**
     * 构建 {@code chage -l} 回查命令 (复用 resetexpiry 的字面量与 sudo 语义).
     *
     * @return 命令串; 失败信息 / 解析由调用方用 {@code ChageOutputParser} 处理
     */
    public static String buildChageListCommand(String targetUsername, AccountType executorType) {
        boolean isRoot = executorType == AccountType.ROOT;
        boolean isSudoPass = executorType == AccountType.SUDO_PASS;
        return ResetExpiryCommands.buildChageListCommand(targetUsername, isRoot, isSudoPass);
    }

    // ============== 解析 / 判定 ==============

    /**
     * 从指纹命令的 stdout 解析 16 位指纹.
     *
     * @param stdout 命令输出 (可 null)
     * @return 16 位 hex 指纹; 输出为空 / 长度不符 / 命中空输入常量 → <b>null (指纹不可得)</b>,
     *         由调用方降级为"弱证据"路径 (而不是伪造一个指纹去做比对)
     */
    public static String parseShadowFingerprint(String stdout) {
        if (stdout == null) return null;
        String s = stdout.trim();
        if (s.length() < FINGERPRINT_LENGTH) return null;
        String fp = s.substring(0, FINGERPRINT_LENGTH);
        if (EMPTY_INPUT_FINGERPRINT.equals(fp)) return null;   // getent 失败: 空输入的哈希
        for (int i = 0; i < fp.length(); i++) {
            char c = fp.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return null;
        }
        return fp;
    }

    // 失败关键词判定已收口到 support.RemoteFailureKeywords:
    //   isSudoAuthFailure          → 原先转发到 ResetExpiryCommands (与该类 + SystemdCommands + file SudoSession 共三份)
    //   isChpasswdPolicyRejection  → 原先本类的 POLICY_REJECT_KEYWORDS (与 resetexpiry 的 CHPASSWD_PAM_FAIL_KEYWORD
    //                                是两套宽窄不一的判据, 现集中一处维护)
    // 为什么不在这里补中文译词: 见该类 javadoc (主防线是命令层的 LC_ALL=C 前缀).
}
