package io.github.alablan.stoneplus.host.ops.changepassword;

/**
 * 主机侧改密的密码策略 — <b>单一真相源</b> (SPEC_CHANGE_PASSWORD §1.5, P1-8).
 * <p>
 * 三处共用同一份规则, 避免"前端说合法 / 生成器产出合法 / 服务端拒绝"的三方漂移:
 * <ol>
 *   <li>服务端提交校验 (单台 / 批量 / 导出预览 三条入口同一 DTO 校验)</li>
 *   <li>生成器<b>出场自校验</b> —— 生成必过校验, 杜绝"一键生成 → 批量全 400"</li>
 *   <li>前端预校验 (镜像规则, 见 {@code stonePlusWeb/src/utils/passwordPolicy.ts})</li>
 * </ol>
 *
 * <h2>规则</h2>
 * <ul>
 *   <li>长度 {@value #MIN_LENGTH}-{@value #MAX_LENGTH}</li>
 *   <li>大写 / 小写 / 数字各 ≥1；<b>符号可选</b>（2026-09-17 用户定稿放宽 —— 原四类各 ≥1 过严，
 *       不少机器账号根本不需要符号强度）</li>
 *   <li><b>禁止 {@code :}</b> —— chpasswd 的 stdin 协议是 {@code user:password}, 冒号会让
 *       用户名与密码的边界错位 (轻则改错账号, 重则把 {@code user:pa} 当成账号名)</li>
 *   <li>禁止换行与其它控制字符 —— 同理, 换行会截断 stdin 行协议</li>
 *   <li>禁止首尾空白类字符 (见 {@link #normalize}) —— 平台侧 {@code HostCredentialService.encrypt}
 *       本来就会静默去掉首尾空白, 若主机侧用未规整的原值, 两边就永久对不上</li>
 * </ul>
 *
 * <h2>为什么不能复用平台的 {@code USER_PASSWORD_WEAK}(40_011)</h2>
 * 那是<b>平台登录密码</b>域的策略 (8-32 位 + 字母数字), 与主机侧 chpasswd 的复杂度要求是两套
 * 独立规则 (很多生产机的 PAM 策略要求 12 位以上 + 四类字符). 复用会把"主机密码策略"的报错
 * 说成"平台账号密码太弱", 让用户去改错地方.
 *
 * <h2>语义边界</h2>
 * 本策略是<b>平台侧下限</b>, 不是主机侧 PAM 策略的镜像 —— 主机可能更严 (pam_pwquality 的
 * minlen / dcredit / 字典检查等). 本地判过不代表远端会接受; 远端拒绝时 chpasswd 会把
 * {@code BAD PASSWORD} 写进 stderr, 由 {@link io.github.alablan.stoneplus.support.RemoteFailureKeywords#isChpasswdPolicyRejection(String)}
 * 归到"新密码不满足主机密码复杂度策略"的失败文案.
 *
 * @author Yanglf
 */
public final class PasswordPolicy {

    /** 最小长度 (2026-09-17 用户定稿: 12 → 6) */
    public static final int MIN_LENGTH = 6;
    /** 最大长度 (留足余量: 多数 PAM 上限 128, 平台侧取 64 控风险) */
    public static final int MAX_LENGTH = 64;

    /**
     * 生成器额外排除的易混字符 (只影响 {@link PasswordGeneratorService} 产出, <b>不限制用户手输</b>).
     * <p>
     * 这些字符在等宽/衬线字体下与 {@code 0/O}, {@code 1/l/I} 互相误读, 而改密后的密码通常要
     * 靠人工抄写核对 (或念给同事) —— 生成器避开它们, 人工核对成本显著降低.
     */
    public static final String AMBIGUOUS_CHARS = "O0oIl1";

    /** 禁止出现的字符 (协议层硬约束, 与 {@link ChangePasswordCommands} 的 stdin 协议绑定) */
    public static final char FORBIDDEN_CHAR = ':';

    private PasswordPolicy() {
    }

    /**
     * 去掉首尾"空白类"字符 —— 与 {@code HostCredentialService.encrypt} 使用<b>同款</b>判定
     * ({@code isWhitespace || isSpaceChar}, 比 {@code trim()}/{@code strip()} 都宽, 覆盖
     * 全角空格 U+3000 / NBSP U+00A0 等).
     * <p>
     * 调用方<b>必须</b>用规整后的值同时构造"平台密文"和"远端 chpasswd 输入", 否则两边会
     * 永久不一致: 平台存的是 trim 过的, 主机上生效的是原始值, 用户按平台查到的那份登不上去.
     *
     * @param raw 原始输入 (null → null)
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        int start = 0;
        int end = raw.length();
        while (start < end && isBlankChar(raw.charAt(start))) start++;
        while (end > start && isBlankChar(raw.charAt(end - 1))) end--;
        return raw.substring(start, end);
    }

    /**
     * 校验密码是否符合策略.
     *
     * @param password <b>已规整</b>的密码 (调用方先走 {@link #normalize})
     * @return null = 通过; 非 null = 中文原因 (直接可展示给用户, 定位到具体缺哪一类字符)
     */
    public static String validate(String password) {
        if (password == null || password.isEmpty()) {
            return "密码不能为空";
        }
        if (password.length() < MIN_LENGTH) {
            return "长度至少 " + MIN_LENGTH + " 位 (当前 " + password.length() + " 位)";
        }
        if (password.length() > MAX_LENGTH) {
            return "长度最多 " + MAX_LENGTH + " 位 (当前 " + password.length() + " 位)";
        }
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c == FORBIDDEN_CHAR) {
                return "不能包含冒号 ':' (与主机改密命令的传输格式冲突)";
            }
            if (Character.isISOControl(c)) {
                return "不能包含换行或控制字符";
            }
            if (Character.isUpperCase(c)) upper = true;
            else if (Character.isLowerCase(c)) lower = true;
            else if (Character.isDigit(c)) digit = true;
            // 符号可选 (2026-09-17 放宽): 不强制, 也不禁止 —— 出现即随它去
        }
        StringBuilder missing = new StringBuilder();
        if (!upper) missing.append("大写字母 ");
        if (!lower) missing.append("小写字母 ");
        if (!digit) missing.append("数字 ");
        if (missing.length() > 0) {
            return "需同时包含大写字母、小写字母、数字 (缺少: " + missing.toString().trim() + ")";
        }
        return null;
    }

    /** 规则的一句话说明 (给前端帮助提示 / 错误兜底文案用, 与 {@link #validate} 同一份规则). */
    public static String describe() {
        return "长度 " + MIN_LENGTH + "-" + MAX_LENGTH + " 位, 需同时包含大写字母、小写字母、数字, "
                + "且不含冒号 ':' 与换行";
    }

    private static boolean isBlankChar(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }
}
