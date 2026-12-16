package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.DeletePreviewResponse;
import io.github.alablan.stoneplus.file.dto.DeleteResult;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.apache.sshd.sftp.client.SftpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 递归删除单元测试 (SPEC_FILE_MANAGEMENT §4.8).
 * <p>
 * 核心回归点: 根路径是普通文件 / 软链时必须作为单条目清单 —
 * 直接 readDir 会被服务器拒绝 (OPENDIR 对文件 SSH_FX_FAILURE), 单文件删除整单失败.
 *
 * @author Yanglf
 */
class FileDeleteServiceTest {

    private static final String FILE_PATH = "/data/file.txt";
    private static final String DIR_PATH = "/data/app";

    private RemoteFileTransportFactory factory;
    private RemoteFileTransport transport;
    private FileDeleteService service;
    private CanonicalPathRef canonicalRef;

    @BeforeEach
    void setUp() {
        factory = mock(RemoteFileTransportFactory.class);
        transport = mock(RemoteFileTransport.class);
        lenient().when(factory.open(any())).thenReturn(transport);
        lenient().when(transport.username()).thenReturn("ops");
        service = new FileDeleteService(factory, new PathGuard(), new StonePlusProperties());
        canonicalRef = new CanonicalPathRef();
    }

    private FileScope hostScope() {
        return new FileScope("h1", "a1", "/data", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22));
    }

    private void stubCanonical(String path) throws IOException {
        when(transport.canonicalPath(path)).thenReturn(path);
    }

    private SftpClient.Attributes regularFile(long size) {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setType(1);
        a.setPermissions(0100644);
        a.setSize(size);
        return a;
    }

    private SftpClient.Attributes directory() {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setType(2);
        a.setPermissions(0040755);
        return a;
    }

    private SftpClient.Attributes symlink() {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setType(3);
        a.setPermissions(0120777);
        return a;
    }

    private SftpClient.DirEntry entry(String name, SftpClient.Attributes attrs) {
        return new SftpClient.DirEntry(name, name, attrs);
    }

    @Test
    void singleFileRootIsPreviewedAsOneItem() throws IOException {
        stubCanonical(FILE_PATH);
        when(transport.lstat(FILE_PATH)).thenReturn(regularFile(123));

        DeletePreviewResponse r = service.preview(hostScope(), FILE_PATH, canonicalRef);

        assertThat(r.totalCount()).isEqualTo(1);
        assertThat(r.truncated()).isFalse();
        assertThat(r.scanLimitHit()).isFalse();
        assertThat(r.items()).hasSize(1);
        assertThat(r.items().get(0).path()).isEqualTo(FILE_PATH);
        assertThat(r.items().get(0).directory()).isFalse();
        assertThat(r.items().get(0).size()).isEqualTo(123);
    }

    @Test
    void singleFileRootIsRemovedNotRmdir() throws IOException {
        stubCanonical(FILE_PATH);
        when(transport.lstat(FILE_PATH)).thenReturn(regularFile(123));

        DeleteResult r = service.delete(hostScope(), FILE_PATH, "删除", canonicalRef);

        assertThat(r.deletedCount()).isEqualTo(1);
        assertThat(r.failedCount()).isZero();
        verify(transport).remove(FILE_PATH);
        verify(transport, never()).rmdir(anyString());
        verify(transport, never()).readDir(anyString());
        assertThat(canonicalRef.get()).isEqualTo(FILE_PATH);
    }

    @Test
    void symlinkRootIsRemovedAsLinkItself() throws IOException {
        stubCanonical(FILE_PATH);
        when(transport.lstat(FILE_PATH)).thenReturn(symlink());

        DeleteResult r = service.delete(hostScope(), FILE_PATH, "删除", canonicalRef);

        assertThat(r.deletedCount()).isEqualTo(1);
        verify(transport).remove(FILE_PATH);
        verify(transport, never()).rmdir(anyString());
    }

    @Test
    void directoryRootPostorderDeleteFilesFirst() throws IOException {
        stubCanonical(DIR_PATH);
        when(transport.lstat(DIR_PATH)).thenReturn(directory());
        when(transport.readDir(DIR_PATH)).thenReturn(List.of(
                entry(".", directory()),
                entry("..", directory()),
                entry("a.txt", regularFile(10)),
                entry("sub", directory())));
        when(transport.readDir(DIR_PATH + "/sub")).thenReturn(List.of(
                entry(".", directory()),
                entry("..", directory())));
        when(transport.lstat(DIR_PATH + "/sub")).thenReturn(directory());

        DeleteResult r = service.delete(hostScope(), DIR_PATH, "删除", canonicalRef);

        assertThat(r.deletedCount()).isEqualTo(3);
        assertThat(r.failedCount()).isZero();
        verify(transport).remove(DIR_PATH + "/a.txt");
        verify(transport).rmdir(DIR_PATH + "/sub");
        verify(transport).rmdir(DIR_PATH);
    }

    @Test
    void wrongConfirmWordIsRejected() throws IOException {
        stubCanonical(FILE_PATH);
        when(transport.lstat(FILE_PATH)).thenReturn(regularFile(123));

        assertThatThrownBy(() -> service.delete(hostScope(), FILE_PATH, "delete", canonicalRef))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ResultCode.FILE_CONFIRM_REQUIRED.getCode()));
        verify(transport, never()).remove(anyString());
    }
}
