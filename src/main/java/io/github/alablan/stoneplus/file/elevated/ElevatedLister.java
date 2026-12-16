package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * 高权限列目录 (V13.5) — {@link SudoCommands#listDir} 的执行 + 空输出歧义的消解.
 *
 * <h2>为什么需要单独一层</h2>
 * 列目录命令是<b>管道</b> ({@code find ... | head -c N}), 退出码来自管道末端:
 * {@code head} 永远成功, 所以"sudo 密码错 / sudoers 没权限 / find 不存在"这些失败
 * <b>都不会体现在退出码上</b>, 只会体现为"输出为空". 而"输出为空"也可能是
 * <b>真的空目录</b> —— 这两者必须区分开, 否则用户提权失败时会看到一个"空目录",
 * 以为目录里什么都没有 (比报错危险得多).
 * <p>
 * 消解办法: 输出为空时补一条 {@code test -d} (同样是提权执行) ——
 * 它不是管道, 退出码与 stderr 都是真的, 于是能拿到真正的失败原因.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ElevatedLister {

    private final StonePlusProperties properties;

    /**
     * 以提权身份列出一层目录.
     *
     * @param dirCanonical 已经过 {@code PathGuard.guardElevated} 的目录路径
     * @throws BusinessException 提权失败 (30_125/126/127) / 目录不存在 (30_110)
     */
    public ElevatedListing.Listing list(SudoSession sudo, String dirCanonical) throws IOException {
        long cap = properties.getFile().getElevatedListMaxBytes();
        RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.listDir(dirCanonical, cap));
        String stdout = r.stdoutText();

        if (stdout.isEmpty()) {
            // 空输出有两种可能, 必须先分清: 提权坏了报提权, 目录不在报不存在
            sudo.assertSudoOk(r, "列目录", dirCanonical);
            RemoteFileTransport.RawExecResult probe = sudo.run(SudoCommands.testDirectory(dirCanonical));
            sudo.assertSudoOk(probe, "列目录", dirCanonical);
            if (!probe.exitOk()) {
                throw new BusinessException(ResultCode.FILE_NOT_FOUND,
                        "账号 " + sudo.username() + " 无法列目录 " + dirCanonical
                                + "（路径不存在, 或不是目录）");
            }
            log.debug("[file] 高权限列目录: {} 为空目录", dirCanonical);
            return new ElevatedListing.Listing(List.of(), false);
        }
        return ElevatedListing.parse(stdout, cap);
    }
}
