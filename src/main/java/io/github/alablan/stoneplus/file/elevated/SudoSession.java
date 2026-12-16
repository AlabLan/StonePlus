package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport.RawExecResult;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.time.Duration;

/**
 * sudo 高权限通道的执行器 (V13.5) — 一次请求一个实例, 不跨请求复用.
 * <p>
 * 只做三件事, 别的都不管:
 * <ol>
 *   <li>拼出"带提权前缀的命令"并执行 ({@link #run})</li>
 *   <li>需要密码时把密码喂进 stdin ({@code sudo -S})</li>
 *   <li>把远端失败翻译成<b>用户看得懂</b>的业务异常 (凭据错 / 没有 sudoers / requiretty 是
 *       三种完全不同的处境, 混成一句"操作失败"等于让用户无从下手)</li>
 * </ol>
 *
 * <h2>明文密码的驻留边界</h2>
 * 密码是构造参数、只存在实例字段里, 生命周期 = 一次请求; 与
 * {@code RemoteFileTransportFactory} 同一口径 (不写静态缓存 / 不打日志 / 不进异常消息).
 * 不在这里现查凭据的原因是 FileIoFactory 已经查过一次, 重复查只是浪费一次
 * DB + AES 解密.
 *
 * <h2>不做运行时 sudo 探测</h2>
 * 账号能不能提权由 {@code host_account.account_type} 决定 (与 systemd 30_093 同口径).
 * 类型登记错了 / 权限被撤销时, 本类会把真实 sudo 报错翻成明确文案 ——
 * 比额外跑一次探测更省而且信息更准.
 *
 * @author Yanglf
 */
@Slf4j
public final class SudoSession {

    // sudo 消息关键词判定已收口到 support.RemoteFailureKeywords (与 resetexpiry / systemd 共用同一份):
    // isSudoAuthFailure / isPasswordRequired / isNotInSudoers / isRequireTty.
    // 这些文案都来自 sudo 自身, 会随远端 locale 本地化 (中文主机上说"抱歉, 请重试");
    // 主防线是 SudoCommands.prefix 的 LC_ALL=C 前置 — 本类只负责把命中的关键词映射到
    // 各业务错误码与"用户该怎么自救"的中文文案.

    private final RemoteFileTransport transport;
    private final AccountType accountType;
    private final String password;
    private final Duration timeout;

    private SudoSession(RemoteFileTransport transport, AccountType accountType,
                        String password, Duration timeout) {
        this.transport = transport;
        this.accountType = accountType;
        this.password = password;
        this.timeout = timeout;
    }

    /**
     * @param accountType 账号类型 (来自 {@code host_account.account_type})
     * @param password    登录密码 — <b>仅 SUDO_PASS 需要</b> (sudo 校验的是登录者自己的密码),
     *                    其它类型传 null; 由调用方从 {@code CredentialProvider} 现取
     */
    public static SudoSession of(RemoteFileTransport transport, AccountType accountType,
                                 String password, Duration timeout) {
        return new SudoSession(transport, accountType, password, timeout);
    }

    public AccountType accountType() {
        return accountType;
    }

    /** 本次请求是否会真的用 sudo (ROOT 只是"不回退到 SFTP"而已, 前缀为空) */
    public boolean usesSudo() {
        return accountType != AccountType.ROOT;
    }

    /** 登录账号名 — 三要素文案用 */
    public String username() {
        return transport.username();
    }

    /**
     * 以<b>提权身份</b>执行裸命令 (不带前缀的命令, 前缀由 {@link SudoCommands#prefix} 加).
     * <p>
     * 注意: 若裸命令是管道 (如 {@code find ... | head -c}), 退出码来自管道末端,
     * 左半段的失败不会体现 —— 这类命令的调用方必须自己处理"输出为空"的分支.
     */
    public RawExecResult run(String bareCommand) throws IOException {
        String command = SudoCommands.prefix(accountType) + bareCommand;
        String stdin = SudoCommands.needsPasswordOnStdin(accountType)
                ? SudoCommands.sudoStdin(password)
                : null;
        return transport.execBytes(command, stdin, timeout);
    }

    /**
     * 以<b>登录用户身份</b>执行 (不加前缀).
     * <p>
     * 只用于临时目录的建立与清理: 提权创建会让 /tmp 里的东西变成 root 属主,
     * 之后连"删掉自己的垃圾"都要再提一次权, 得不偿失.
     */
    public RawExecResult runAsLogin(String command) throws IOException {
        return transport.execBytes(command, null, timeout);
    }

    /**
     * 校验远端命令确实成功, 否则翻成业务异常 (严格版 — 命令自身非零退出也算失败).
     *
     * @param action 操作动词 ("读取" / "写入" / "列目录" ...) — 进错误文案
     * @param path   目标路径 — 三要素文案的"目标" (SPEC §5.1)
     */
    public void assertOk(RawExecResult r, String action, String path) {
        if (r.exitOk()) {
            return;
        }
        BusinessException sudoLevel = sudoLevelFailure(r, action, path);
        if (sudoLevel != null) {
            throw sudoLevel;
        }
        throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                "账号 " + who() + " 高权限" + action + " " + path + "（远端返回：" + failureReason(r) + "）");
    }

    /**
     * 宽松版 — <b>只在失败来自提权环节时</b>抛异常 (认证失败 / 不在 sudoers / requiretty / 没有 sudo / 超时).
     * <p>
     * 用于 "非零退出有多种解释" 的命令: 例如 {@code readlink -f} 对不存在的路径返回非 0,
     * 那是正常的业务失败 (→ FILE_NOT_FOUND), 不该被误报成"提权坏了";
     * 反过来提权坏了也不能被误报成"文件不存在" —— 必须先分清责任方再决定文案.
     */
    public void assertSudoOk(RawExecResult r, String action, String path) {
        if (r.exitOk()) {
            return;
        }
        BusinessException sudoLevel = sudoLevelFailure(r, action, path);
        if (sudoLevel != null) {
            throw sudoLevel;
        }
        log.debug("[file] 高权限{} {} 命令自身失败 (非提权问题): {}", action, path,
                failureReason(r));
    }

    /** 提权环节的失败 (与命令自身失败区分开) — 非提权问题返回 null */
    private BusinessException sudoLevelFailure(RawExecResult r, String action, String path) {
        String who = who();
        if (r.timedOut()) {
            return new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                    "账号 " + who + " 高权限" + action + " " + path + "（远端命令超时未返回）");
        }
        if (RemoteFailureKeywords.isSudoAuthFailure(r.stderr())) {
            return new BusinessException(ResultCode.FILE_SUDO_AUTH_FAILED,
                    "账号 " + who + " 高权限" + action + " " + path
                            + "（sudo 拒绝: 密码校验未通过。该账号的 sudo 密码与登录密码不一致）");
        }
        if (RemoteFailureKeywords.isPasswordRequired(r.stderr())) {
            return new BusinessException(ResultCode.FILE_SUDO_AUTH_FAILED,
                    "账号 " + who + " 高权限" + action + " " + path
                            + "（远端 sudo 要求输入密码, 但该账号登记为免密类型,"
                            + " 请在 SSH 账号清单核对账号类型）");
        }
        if (RemoteFailureKeywords.isNotInSudoers(r.stderr())) {
            return new BusinessException(ResultCode.FILE_NO_SUDO_PRIVILEGE,
                    "账号 " + who + " 高权限" + action + " " + path
                            + "（远端 sudoers 未授予该账号提权权限，请核对账号类型登记）");
        }
        if (RemoteFailureKeywords.isRequireTty(r.stderr())) {
            return new BusinessException(ResultCode.FILE_SUDO_REQUIRE_TTY,
                    "账号 " + who + " 高权限" + action + " " + path
                            + "（远端 sudoers 配置了 requiretty，非交互通道无法提权）");
        }
        if (r.exitCode() != null && r.exitCode() == 127) {
            return new BusinessException(ResultCode.FILE_OP_UNSUPPORTED,
                    "账号 " + who + " 高权限" + action + " " + path
                            + "（远端没有 sudo 或命令不存在，高权限通道不可用）");
        }
        return null;
    }

    /** 三要素文案的"账号"段 */
    private String who() {
        String username = transport.username();
        return username == null ? "?" : username + "@";
    }

    /**
     * 远端命令失败原因 — stderr 首个非空行 → stdout 首个非空行 → 退出码.
     * <p>
     * 与 {@code FileWriteService.failureReason} 同一取舍: {@code sudo} 把提示写 stderr,
     * 但有些命令 (如 {@code find} 的抱怨被 2>/dev/null 吞掉后) 只剩 stdout ——
     * 三条都有信息量时优先给"更像原因"的那条.
     */
    public static String failureReason(RawExecResult r) {
        String first = firstNonBlankLine(r.stderr());
        if (first != null) {
            return first;
        }
        first = firstNonBlankLine(r.stdout() == null ? null
                : new String(r.stdout(), java.nio.charset.StandardCharsets.UTF_8));
        if (first != null) {
            return first;
        }
        return r.exitCode() == null ? "未知退出码" : "命令退出码 " + r.exitCode();
    }

    private static String firstNonBlankLine(String text) {
        if (text == null) {
            return null;
        }
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return null;
    }
}
