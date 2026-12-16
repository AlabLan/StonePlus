package io.github.alablan.stoneplus.ssh.shell;

/**
 * 出站数据消费者 — Observer 回调.
 * <p>
 * 由 {@link ShellSession} 在收到远端数据时回调, 典型实现是把字节推给 WebSocket.
 * <p>
 * <b>设计要点</b>:
 * <ul>
 *     <li><b>传原始字节, 不做字符解码</b> — UTF-8 是多字节编码, 一个中文字符可能被拆在
 *         两个回调里, 任何一处按字符处理都会产生乱码. 解码交给最终消费者 (xterm.js) 统一做.</li>
 *     <li><b>带 offset / length</b> — 避免为了切分而 {@code Arrays.copyOfRange},
 *         终端是高吞吐场景, 减少一次数组拷贝是有意义的.</li>
 *     <li><b>允许阻塞</b> — 实现方可以在这里做背压 (如等待 WebSocket 发送缓冲腾出空间),
 *         但必须自行控制阻塞上限, 否则会拖住 SSH 框架的读线程.</li>
 * </ul>
 *
 * @author Yanglf
 */
@FunctionalInterface
public interface OutputSink {

    /**
     * 消费一段出站数据.
     *
     * @param chunk  缓冲区 — 实现方不得持有引用 (该数组可能被复用)
     * @param offset 起始下标
     * @param length 有效长度
     */
    void accept(byte[] chunk, int offset, int length);

    /** 消费整个数组 — 便利方法, 等价于 {@code accept(chunk, 0, chunk.length)} */
    default void accept(byte[] chunk) {
        accept(chunk, 0, chunk.length);
    }
}
