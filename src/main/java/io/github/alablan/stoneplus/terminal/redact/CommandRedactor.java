package io.github.alablan.stoneplus.terminal.redact;

/**
 * 命令脱敏器 — Chain of Responsibility 的一个节点.
 * <p>
 * 实现约定:
 * <ul>
 *     <li><b>无状态</b> — Spring 单例; 跨行状态 (如 sudo -S) 由
 *         {@code CommandExtractor} 持有, 不在这里</li>
 *     <li><b>每个节点只认一种密码模式</b> — 命中返回脱敏后的命令 (非 null),
 *         不命中返回 null, 文本保持不变交给下一个节点</li>
 *     <li><b>入参可能是前面节点处理过的结果</b> — {@code RedactionChain} 逐个
 *         顺序应用, 后置节点须对"任意文本"幂等健壮 (对已脱敏的 MASK 再次匹配
 *         应无副作用)</li>
 *     <li><b>保留命令骨架</b> — {@code sudo -S rm -rf /tmp/x} 脱敏后仍应可读,
 *         只抹密码本身, 不抹整行 (整行抹掉会让审计失去排障价值)</li>
 * </ul>
 * <p>
 * 方向性错误的不对称: <b>误脱敏 (把端口抹成 ******) 代价小, 漏脱敏 (明文密码进库)
 * 代价大</b> — 拿不准的按脱敏处理.
 *
 * @author Yanglf
 */
@FunctionalInterface
public interface CommandRedactor {

    /** 脱敏占位符 — 长度刻意与常见密码量级接近, 不泄露密码长度信息 */
    String MASK = "******";

    /**
     * 对当前文本做一次脱敏变换.
     *
     * @param command 当前命令文本 (可能是前面节点处理后的结果)
     * @return 脱敏后的命令; null 表示本节点不适用, 文本保持原样交给下一个节点
     */
    String redact(String command);
}
