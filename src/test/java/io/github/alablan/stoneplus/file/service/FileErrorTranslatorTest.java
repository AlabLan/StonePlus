package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.junit.jupiter.api.Test;

import java.io.UncheckedIOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SFTP 状态码映射与三要素文案单元测试 (SPEC_FILE_MANAGEMENT §5.1 / §5.2).
 *
 * @author Yanglf
 */
class FileErrorTranslatorTest {

    @Test
    void statusToResultCodeMapping() {
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_NO_SUCH_FILE))
                .isEqualTo(ResultCode.FILE_NOT_FOUND);
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_PERMISSION_DENIED))
                .isEqualTo(ResultCode.FILE_PERMISSION_DENIED);
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_NO_CONNECTION))
                .isEqualTo(ResultCode.HOST_CONNECT_FAILED);
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_NO_SPACE_ON_FILESYSTEM))
                .isEqualTo(ResultCode.FILE_NO_SPACE);
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_QUOTA_EXCEEDED))
                .isEqualTo(ResultCode.FILE_NO_SPACE);
        assertThat(FileErrorTranslator.statusToResultCode(SftpConstants.SSH_FX_OP_UNSUPPORTED))
                .isEqualTo(ResultCode.FILE_OP_UNSUPPORTED);
        // 未知状态兜底
        assertThat(FileErrorTranslator.statusToResultCode(999))
                .isEqualTo(ResultCode.FILE_OPERATION_FAILED);
    }

    @Test
    void describeCoversCommonStatuses() {
        assertThat(FileErrorTranslator.describe(SftpConstants.SSH_FX_PERMISSION_DENIED)).isEqualTo("权限不足");
        assertThat(FileErrorTranslator.describe(SftpConstants.SSH_FX_NO_SUCH_FILE)).isEqualTo("文件或目录不存在");
        assertThat(FileErrorTranslator.describe(SftpConstants.SSH_FX_NO_SPACE_ON_FILESYSTEM)).isEqualTo("磁盘空间不足");
    }

    @Test
    void translateBuildsThreeElementMessage() {
        // 三要素: 账号 + 路径 + 远端原始错误 (含 SFTP 状态码锚点)
        SftpException e = new SftpException(SftpConstants.SSH_FX_PERMISSION_DENIED, "Permission denied");
        BusinessException be = FileErrorTranslator.translate(e, "读取", "ops", "/var/log/nginx");
        assertThat(be.getCode()).isEqualTo(ResultCode.FILE_PERMISSION_DENIED.getCode());
        assertThat(be.getMessage())
                .contains("账号 ops")
                .contains("无法读取 /var/log/nginx")
                .contains("权限不足")
                .contains("SFTP 错误 " + SftpConstants.SSH_FX_PERMISSION_DENIED);
    }

    @Test
    void wrapDelegatesBusinessExceptionUntouched() {
        BusinessException original = new BusinessException(ResultCode.FILE_PATH_OUT_OF_SCOPE, "越界");
        assertThat(FileErrorTranslator.wrap(original, "读取", "ops", "/x")).isSameAs(original);
    }

    @Test
    void wrapTranslatesSftpException() {
        SftpException e = new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file");
        BusinessException be = FileErrorTranslator.wrap(e, "删除", "ops", "/tmp/ghost");
        assertThat(be.getCode()).isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
        assertThat(be.getMessage()).contains("无法删除 /tmp/ghost");
    }

    @Test
    void wrapUnwrapsUncheckedIOExceptionCausedBySftpException() {
        // MINA readEntries 惰性迭代: SftpDirEntryIterator.load() 把 SftpException 包成
        // UncheckedIOException (Iterator 不能抛受检异常) — 必须解包, 否则普通账号列 /root
        // 的"权限不足"被误分类成 30_112 + 泄漏异常类名 (2026-09-16 实测)
        SftpException cause = new SftpException(SftpConstants.SSH_FX_PERMISSION_DENIED, "Permission denied");
        UncheckedIOException e = new UncheckedIOException(cause);

        BusinessException be = FileErrorTranslator.wrap(e, "遍历", "appuser", "/root");

        assertThat(be.getCode()).isEqualTo(ResultCode.FILE_PERMISSION_DENIED.getCode());
        assertThat(be.getMessage())
                .contains("账号 appuser")
                .contains("无法遍历 /root")
                .contains("权限不足")
                .doesNotContain("UncheckedIOException");
    }

    @Test
    void wrapUncheckedIOExceptionWithPlainIoCause_translatesAsConnectFailure() {
        UncheckedIOException e = new UncheckedIOException(new java.io.IOException("connection reset"));

        BusinessException be = FileErrorTranslator.wrap(e, "遍历", "ops", "/var/log");

        assertThat(be.getCode()).isEqualTo(ResultCode.HOST_CONNECT_FAILED.getCode());
        assertThat(be.getMessage()).contains("远端连接异常");
    }

    @Test
    void wrapUnrelatedRuntimeException_stillFallsBackToOperationFailed() {
        BusinessException be = FileErrorTranslator.wrap(new IllegalStateException("boom"), "遍历", "ops", "/x");

        assertThat(be.getCode()).isEqualTo(ResultCode.FILE_OPERATION_FAILED.getCode());
        assertThat(be.getMessage()).contains("IllegalStateException");
    }
}
