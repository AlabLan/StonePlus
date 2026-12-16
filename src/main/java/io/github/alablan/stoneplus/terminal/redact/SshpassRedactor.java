package io.github.alablan.stoneplus.terminal.redact;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * {@code sshpass -p <密码>} 专用脱敏.
 * <p>
 * 单独一个节点而非并入 {@link OptionPasswordRedactor}: sshpass 的密码是
 * <b>独立位置参数</b>后的裸值, 语义与 {@code mysql -p} 不同; 分开写让每个
 * 节点的正则保持最小, 改坏一个不影响另一个.
 *
 * @author Yanglf
 */
@Component
public class SshpassRedactor implements CommandRedactor {

    private static final Pattern PATTERN =
            Pattern.compile("(\\bsshpass\\s+-p\\s+)(\\S+)");

    @Override
    public String redact(String command) {
        if (!PATTERN.matcher(command).find()) {
            return null;
        }
        return PATTERN.matcher(command).replaceAll("$1" + MASK);
    }
}
