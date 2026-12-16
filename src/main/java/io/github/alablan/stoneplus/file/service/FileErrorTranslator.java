package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * SFTP 状态码 → 三要素中文文案翻译器 (SPEC_FILE_MANAGEMENT §5).
 * <p>
 * 三要素: <b>当前账号 + 目标路径 + 远端原始错误</b> —
 * {@code 账号 ops 无法读取 /var/log/nginx（远端返回：权限不足, SFTP 错误 3）}.
 * 保留 SFTP 状态码是排查锚点, 不是给用户的解法建议 (平台不对用户的主机配置指手画脚).
 *
 * @author Yanglf
 */
public final class FileErrorTranslator {

    private FileErrorTranslator() {
    }

    /**
     * SftpException → 业务异常.
     *
     * @param e        远端 SFTP 异常
     * @param verb     操作动词 ("读取" / "写入" / "删除" ...)
     * @param username SSH 账号名
     * @param path     目标路径 (canonical 后)
     */
    public static BusinessException translate(SftpException e, String verb, String username, String path) {
        ResultCode code = statusToResultCode(e.getStatus());
        return new BusinessException(code, message(verb, username, path, describe(e.getStatus()), e.getStatus()), e);
    }

    /** 通用 IO 异常 → 业务异常 (连接断开等, 无 SFTP 状态码) */
    public static BusinessException translate(IOException e, String verb, String username, String path) {
        return new BusinessException(ResultCode.HOST_CONNECT_FAILED,
                "账号 " + username + " 无法" + verb + " " + path + "（远端连接异常, 请稍后重试）", e);
    }

    /** 操作动词 → ResultCode 的兜底封装: 包住 SftpException / IOException 统一翻译 */
    public static BusinessException wrap(Exception e, String verb, String username, String path) {
        if (e instanceof SftpException se) {
            return translate(se, verb, username, path);
        }
        if (e instanceof IOException ioe) {
            return translate(ioe, verb, username, path);
        }
        if (e instanceof BusinessException be) {
            return be;
        }
        // MINA 的 readEntries 是惰性迭代: SftpDirEntryIterator.load() 在 Iterator 里
        // 无法抛受检异常, 会把底层 SftpException (status 3 = 权限不足等) 包成
        // UncheckedIOException 抛出 —— 解包后按 cause 原类型重新翻译, 否则
        // "列 /root 权限不足"会被误分类成 30_112 + 泄漏异常类名 (2026-09-16 实测)
        if (e instanceof UncheckedIOException uio && uio.getCause() != null) {
            return wrap(uio.getCause(), verb, username, path);
        }
        return new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                "账号 " + username + " 无法" + verb + " " + path + "（系统异常: " + e.getClass().getSimpleName() + "）", e);
    }

    public static String message(String verb, String username, String path, String remoteReason, int status) {
        return "账号 " + username + " 无法" + verb + " " + path
                + "（远端返回：" + remoteReason + ", SFTP 错误 " + status + "）";
    }

    /** SFTP 状态码 → ResultCode (SPEC §5.2 映射表) */
    public static ResultCode statusToResultCode(int status) {
        return switch (status) {
            case SftpConstants.SSH_FX_NO_SUCH_FILE -> ResultCode.FILE_NOT_FOUND;
            case SftpConstants.SSH_FX_PERMISSION_DENIED -> ResultCode.FILE_PERMISSION_DENIED;
            case SftpConstants.SSH_FX_NO_CONNECTION -> ResultCode.HOST_CONNECT_FAILED;
            case SftpConstants.SSH_FX_NO_SPACE_ON_FILESYSTEM,
                 SftpConstants.SSH_FX_QUOTA_EXCEEDED -> ResultCode.FILE_NO_SPACE;
            case SftpConstants.SSH_FX_OP_UNSUPPORTED -> ResultCode.FILE_OP_UNSUPPORTED;
            default -> ResultCode.FILE_OPERATION_FAILED;
        };
    }

    /** SFTP 状态码 → 中文短语 */
    public static String describe(int status) {
        return switch (status) {
            case SftpConstants.SSH_FX_NO_SUCH_FILE -> "文件或目录不存在";
            case SftpConstants.SSH_FX_PERMISSION_DENIED -> "权限不足";
            case SftpConstants.SSH_FX_FAILURE -> "操作失败";
            case SftpConstants.SSH_FX_BAD_MESSAGE -> "协议异常";
            case SftpConstants.SSH_FX_NO_CONNECTION -> "连接已断开";
            case SftpConstants.SSH_FX_OP_UNSUPPORTED -> "服务器不支持此操作";
            case SftpConstants.SSH_FX_INVALID_HANDLE -> "文件句柄失效";
            case SftpConstants.SSH_FX_NO_SPACE_ON_FILESYSTEM -> "磁盘空间不足";
            case SftpConstants.SSH_FX_QUOTA_EXCEEDED -> "超出配额";
            case SftpConstants.SSH_FX_UNKNOWN_PRINCIPAL -> "属主无效";
            case SftpConstants.SSH_FX_FILE_CORRUPT -> "文件已损坏";
            default -> "操作失败";
        };
    }
}
