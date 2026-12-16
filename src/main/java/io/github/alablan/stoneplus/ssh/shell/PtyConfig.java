package io.github.alablan.stoneplus.ssh.shell;

/**
 * PTY (伪终端) 参数.
 * <p>
 * {@code term} 决定 {@code TERM} 环境变量, 直接影响远端程序是否输出颜色与光标控制序列:
 * <ul>
 *     <li>{@code dumb} / 不设 — vim / top 会退化成逐行打印, 甚至报错 "Terminal too dumb"</li>
 *     <li>{@code xterm} — 可用, 但只有 16 色</li>
 *     <li>{@code xterm-256color} — 推荐, 现代发行版默认 terminfo 都带</li>
 * </ul>
 * <p>
 * {@code columns} / {@code lines} 是初始窗口大小, 之后由 {@link ShellSession#resize}
 * 跟随浏览器窗口变化.
 *
 * @param term    TERM 环境变量值
 * @param columns 初始列数
 * @param lines   初始行数
 * @author Yanglf
 */
public record PtyConfig(String term, int columns, int lines) {

    public static final String DEFAULT_TERM = "xterm-256color";
    public static final int DEFAULT_COLUMNS = 120;
    public static final int DEFAULT_LINES = 32;

    /**
     * 容错构造 — 外部传入非法值时回落到默认值, 而非抛异常.
     * <p>
     * 理由: PTY 参数出错不该让整个会话建立失败, 降级到可用配置比报错更符合运维预期
     * (列数传 0 最多是显示错位, 不是致命错误).
     */
    public PtyConfig {
        if (term == null || term.isBlank()) {
            term = DEFAULT_TERM;
        }
        if (columns <= 0) {
            columns = DEFAULT_COLUMNS;
        }
        if (lines <= 0) {
            lines = DEFAULT_LINES;
        }
    }

    public static PtyConfig defaults() {
        return new PtyConfig(DEFAULT_TERM, DEFAULT_COLUMNS, DEFAULT_LINES);
    }
}
