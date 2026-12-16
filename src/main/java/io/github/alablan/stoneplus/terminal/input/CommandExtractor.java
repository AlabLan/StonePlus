package io.github.alablan.stoneplus.terminal.input;

import io.github.alablan.stoneplus.terminal.redact.RedactionChain;

import java.util.function.BiConsumer;

/**
 * 命令提取器 — 入站管道的组装者, <b>每个会话独立实例</b>.
 * <p>
 * 管道: {@link AnsiEscapeFilter} (剥转义) → {@link LineAccumulator} (切行) →
 * {@link RedactionChain} (脱敏) → 回调 (落审计).
 * <p>
 * 额外携带一项<b>跨行状态</b>: {@code sudo -S} 的密码是<b>独立的下一行输入</b>
 * (sudo 从 stdin 读密码, 不在命令行参数里), 因此命中 {@code sudo -S} 的行之后,
 * 紧随的一行几乎必然是明文密码 — 直接整体替换为 ******, 不进正则猜.
 * <p>
 * 为什么不做单例: {@code expectPassword} 是会话内状态, 多会话共享会串台
 * (A 会话的 sudo 状态让 B 会话的下一条命令被误脱敏).
 *
 * @author Yanglf
 */
public class CommandExtractor {

    private final AnsiEscapeFilter ansiFilter = new AnsiEscapeFilter();
    private final RedactionChain redactionChain;
    private final BiConsumer<String, Boolean> lineConsumer;
    private final LineAccumulator accumulator;

    /** 上一行命中 sudo -S → 本行视为密码输入 */
    private boolean expectPassword;

    /**
     * @param redactionChain Spring 单例的无状态脱敏链
     * @param lineConsumer   产出回调: (脱敏后的命令, 是否发生过脱敏)
     */
    public CommandExtractor(RedactionChain redactionChain, BiConsumer<String, Boolean> lineConsumer) {
        this.redactionChain = redactionChain;
        this.lineConsumer = lineConsumer;
        this.accumulator = new LineAccumulator(this::onLine);
    }

    /** 喂入一段原始入站字节 (未经任何处理) */
    public void feed(byte[] chunk, int offset, int length) {
        byte[] filtered = ansiFilter.filter(chunk, offset, length);
        if (filtered != null && filtered.length > 0) {
            accumulator.feed(filtered, 0, filtered.length);
        }
    }

    private void onLine(String rawLine) {
        String command;
        boolean redacted;
        if (expectPassword) {
            command = "******";
            redacted = true;
        } else {
            RedactionChain.RedactResult result = redactionChain.redact(rawLine);
            command = result.text();
            redacted = result.redacted();
        }
        // 宽松匹配: sudo 后任意位置出现 -S 即认为走 stdin 密码模式.
        // false positive (比如 grep 'sudo -S' log.txt) 的代价只是下一条命令被脱敏,
        // 反过来 false negative 的代价是明文密码进审计表 — 两个方向的错误不对称.
        expectPassword = command.startsWith("sudo ") && command.contains(" -S");
        lineConsumer.accept(command, redacted);
    }
}
