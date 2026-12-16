package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;
import java.io.Serializable;

/**
 * 单条 SSH 命令执行日志记录.
 * <p>
 * 由 {@link LoggingSshConnection} 自动采集, 捆绑到 item 表的 {@code command_log} JSON 列.
 * <p>
 * 字段说明:
 * <ul>
 *     <li>{@code seq} - 执行顺序 (从 1 开始)</li>
 *     <li>{@code cmd} - 命令文本 (敏感内容已脱敏)</li>
 *     <li>{@code exit} - exit code</li>
 *     <li>{@code stdout} / {@code stderr} - 输出 (超过 4KB 截断)</li>
 *     <li>{@code ms} - 耗时毫秒</li>
 *     <li>{@code path} - 大输出落盘路径 (可选, stdout 超 4KB 时非 null)</li>
 * </ul>
 *
 * @author Yanglf
 */
public record CommandRecord(
        int seq,
        String cmd,
        int exit,
        String stdout,
        String stderr,
        long ms,
        String path
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
