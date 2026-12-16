package io.github.alablan.stoneplus.terminal.redact;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 脱敏责任链 — Chain of Responsibility 的装配与入口.
 * <p>
 * Spring 自动收集所有 {@link CommandRedactor} bean, <b>逐个顺序应用</b>:
 * 每个命中的节点都基于上一个节点的结果再做变换, 全部节点跑完返回最终文本.
 * 必须"全量应用"而非"首个命中即止" — 一条命令里可能同时出现多种凭据
 * (如 {@code sshpass -p x ... mysql -u root -psecret}), 首命中即止会让
 * 后出现的凭据原文进审计表, 是明文密码泄露.
 * <p>
 * 新增密码模式 = 新增一个 {@code @Component} 实现类, 本类与主流程零改动 —
 * 开闭原则的直接兑现点.
 * <p>
 * 节点本身无状态, 本类因此可做单例; 跨行状态 (sudo -S 的密码在下一行)
 * 由 {@code CommandExtractor} (每会话实例) 持有, 刻意不放进链里.
 *
 * @author Yanglf
 */
@Component
public class RedactionChain {

    private final List<CommandRedactor> redactors;

    public RedactionChain(List<CommandRedactor> redactors) {
        this.redactors = redactors != null ? List.copyOf(redactors) : List.of();
    }

    /**
     * 依次应用全部脱敏节点 — 每个命中的节点变换当前文本, 不命中的节点跳过.
     *
     * @param command 原始命令行
     * @return 脱敏结果: text 永远非 null; redacted=true 表示发生过替换
     */
    public RedactResult redact(String command) {
        String current = command;
        boolean hit = false;
        for (CommandRedactor redactor : redactors) {
            try {
                String masked = redactor.redact(current);
                if (masked != null) {
                    current = masked;
                    hit = true;
                }
            } catch (Exception e) {
                // 单个节点正则炸了 (理论不会, 兜底) 不影响其余节点, 更不影响命令本身
            }
        }
        return new RedactResult(current, hit);
    }

    /**
     * @param text     脱敏后的命令文本 (未命中时与原文相同)
     * @param redacted true=发生过脱敏, 落库时同步写 terminal_session_command.redacted
     */
    public record RedactResult(String text, boolean redacted) {
    }
}
