package io.github.alablan.stoneplus.terminal.input;

/**
 * 入站过滤器 — Pipes and Filters 管道的一个阶段.
 * <p>
 * <b>有状态接口</b>: 与常见的无状态 Filter 不同, ANSI 转义序列可能跨 WebSocket 帧
 * (半个 {@code ESC[2J} 在上一帧、另一半在下一帧), 因此实现类必须持有跨帧状态,
 * <b>每个会话独立实例</b>, 不得做成 Spring 单例.
 *
 * @author Yanglf
 */
@FunctionalInterface
public interface InputFilter {

    /**
     * 处理一段入站字节.
     *
     * @param chunk  输入缓冲
     * @param offset 起始下标
     * @param length 有效长度
     * @return 处理后的字节; {@code null} 表示本阶段吞掉了全部输入 (管道终止)
     */
    byte[] filter(byte[] chunk, int offset, int length);
}
