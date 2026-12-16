package io.github.alablan.stoneplus.common.util;

/**
 * Shell 单引号引用工具 — 探测命令 (file --mime-encoding / md5sum / id) 拼进远端 shell 前必须过这一关.
 * <p>
 * 文件路径来自用户输入, 若不转义, 一个 {@code foo'; rm -rf /; echo '} 就能在远端执行任意命令.
 * <p>
 * POSIX 单引号规则: 单引号内所有字符均按字面解释 (无转义序列), 唯一无法表达的是单引号本身 —
 * 标准解法是 <b>结束引号 + 转义引号 + 重新开始引号</b>: {@code it's} → {@code 'it'\''s'}.
 *
 * @author Yanglf
 */
public final class ShellQuote {

    private ShellQuote() {
    }

    /**
     * POSIX 单引号包裹 — 恒定安全: 无论输入含何种字符, 输出都是一个字面量参数.
     *
     * @param raw 原始字符串 (路径 / 用户名等)
     * @return 可安全拼入 shell 命令的字面量
     */
    public static String quote(String raw) {
        if (raw == null) {
            return "''";
        }
        return "'" + raw.replace("'", "'\\''") + "'";
    }
}
