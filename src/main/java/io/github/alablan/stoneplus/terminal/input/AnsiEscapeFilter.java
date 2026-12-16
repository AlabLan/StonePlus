package io.github.alablan.stoneplus.terminal.input;

import java.io.ByteArrayOutputStream;

/**
 * 剥离 ANSI 转义序列 — 入站管道第一阶段.
 * <p>
 * 用户输入里混着终端控制序列 (光标移动 {@code ESC[A}、清屏 {@code ESC[2J}、
 * 补全菜单刷新等), 它们不是"命令内容", 不该进审计表.
 * <p>
 * 状态机 (跨帧):
 * <pre>
 *   GROUND ──0x1b──> ESC ──'['──> CSI ──0x40..0x7E──> GROUND
 *                      └──']'──> OSC ──BEL/ST──> GROUND
 * </pre>
 * <p>
 * 只处理输入侧最常见的三类; 冷门序列 (DCS / APC) 误留几个字节进审计无伤大雅,
 * 不追求完美状态机 — <b>宁可漏删, 不可误删正常输入</b>.
 *
 * @author Yanglf
 */
public class AnsiEscapeFilter implements InputFilter {

    private enum Phase { GROUND, ESC, CSI, OSC }

    private static final byte ESC = 0x1b;
    private static final byte BEL = 0x07;

    private Phase phase = Phase.GROUND;

    @Override
    public byte[] filter(byte[] chunk, int offset, int length) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(length);
        for (int i = 0; i < length; i++) {
            byte b = chunk[offset + i];
            switch (phase) {
                // 正常态: 透传, 遇 ESC 进入转义态
                case GROUND -> {
                    if (b == ESC) {
                        phase = Phase.ESC;
                    } else {
                        out.write(b);
                    }
                }
                // ESC 后第一个字节决定序列类型
                case ESC -> {
                    if (b == '[') {
                        phase = Phase.CSI;
                    } else if (b == ']') {
                        phase = Phase.OSC;
                    } else {
                        // 单字符转义 (ESC 7 / ESC 8 等): 整体吞掉.
                        // 注意: ESC 后跟的"非转义"字节 (如 \r) 也会一起被吞 —
                        // 这是刻意行为. ESC 是转义前缀, 用户单独敲 ESC (取消键/
                        // 前缀键) 时, 紧随的字节几乎总是下一个独立按键, 与其纠结
                        // 还原 ESC 语义, 不如整段不记 (宁可漏删, 不可误记).
                        // 该字节已由 Handler 原样透传给远端, 真实终端行为不受影响,
                        // 只是审计侧少切一行.
                        phase = Phase.GROUND;
                    }
                }
                // CSI: 吃到 0x40..0x7E 区间的终止符为止 (字母/[@\]^_等)
                case CSI -> {
                    if (b >= 0x40 && b <= 0x7e) {
                        phase = Phase.GROUND;
                    }
                }
                // OSC: 以 BEL 或 ST (ESC \ — 此处的 '\' 已在 ESC 态被消费, 到不了这里;
                // 实践中 xterm 补全/标题类 OSC 用 BEL 结尾) 结束
                case OSC -> {
                    if (b == BEL || b == '\\') {
                        phase = Phase.GROUND;
                    }
                }
            }
        }
        return out.size() == 0 ? null : out.toByteArray();
    }
}
