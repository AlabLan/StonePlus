package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckItem;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckResponse;
import io.github.alablan.stoneplus.file.dto.UploadResult;
import io.github.alablan.stoneplus.file.io.FileIoFactory;
import io.github.alablan.stoneplus.file.transport.MultipartStreamingUploadWriter;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FileWriteService#precheck} 单测 (mock factory / transport, 不连真机).
 * <p>
 * 锁定的核心不变量: <b>预检的存在性判定必须与上传兜底完全同口径</b> ——
 * 两处不一致会出现"预检说不存在、上传说存在"的自相矛盾体验, 这正是把
 * lstat 判定收口成一个 {@code lstatOrNull} 的原因. 最后一条用例专门验证这一点.
 * <p>
 * 打桩约定: 未打桩的 {@code lstat} 返回 null, 语义上正好等价于"远端无同名",
 * 所以只有需要"探测抛异常"的用例才显式打桩, 且必须用 {@code doThrow(...).when(mock)}
 * —— {@code when(mock.lstat(x))} 会先真的执行一次 mock, 把已配置的 thenThrow 引爆.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class FileWriteServicePrecheckTest {

    @Mock
    private RemoteFileTransportFactory factory;
    @Mock
    private PathGuard pathGuard;
    @Mock
    private MultipartStreamingUploadWriter uploadWriter;
    @Mock
    private RemoteFileTransport transport;
    /** V13.5: 编辑保存按请求选通道; 本测试类只覆盖上传 / 预检 (SFTP 路径), 故桩为空 */
    @Mock
    private FileIoFactory fileIoFactory;

    private FileWriteService service;

    @BeforeEach
    void setUp() {
        service = new FileWriteService(factory, pathGuard, uploadWriter, new StonePlusProperties(),
                fileIoFactory);
    }

    @Test
    void noConflict_allAbsent_andOrderMatchesRequest() throws Exception {
        stubOpenAndTargetDir();

        UploadPrecheckResponse r = service.precheck(scope(), "/data",
                List.of("a.txt", "b.bin"), new CanonicalPathRef());

        assertThat(r.targetDir()).isEqualTo("/data");
        assertThat(r.items()).extracting(UploadPrecheckItem::name).containsExactly("a.txt", "b.bin");
        assertThat(r.items()).allSatisfy(i -> {
            assertThat(i.exists()).isFalse();
            assertThat(i.directory()).isFalse();
            assertThat(i.size()).isNull();
            assertThat(i.modifyTime()).isNull();
        });
    }

    @Test
    void conflict_fileExists_returnsSizeAndModifyTime() throws Exception {
        stubOpenAndTargetDir();
        Instant mtime = Instant.parse("2026-09-14T08:30:00Z");
        when(transport.lstat("/data/app.jar")).thenReturn(file(85_683_084L, mtime));

        UploadPrecheckItem item = service.precheck(scope(), "/data", List.of("app.jar"),
                new CanonicalPathRef()).items().get(0);

        assertThat(item.name()).isEqualTo("app.jar");
        assertThat(item.exists()).isTrue();
        assertThat(item.directory()).isFalse();
        assertThat(item.size()).isEqualTo(85_683_084L);
        assertThat(item.modifyTime()).isEqualTo(mtime);
    }

    @Test
    void conflict_directory_markedAsDirectory() throws Exception {
        // 同名项是目录 — 前端据此禁用「覆盖」(SFTP 写不进已存在的目录)
        stubOpenAndTargetDir();
        when(transport.lstat("/data/logs")).thenReturn(directory());

        UploadPrecheckItem item = service.precheck(scope(), "/data", List.of("logs"),
                new CanonicalPathRef()).items().get(0);

        assertThat(item.exists()).isTrue();
        assertThat(item.directory()).isTrue();
    }

    @Test
    void targetDirMissing_failsBeforeProbingAnyName() throws Exception {
        // 目录不存在时对子路径 lstat 会拿到 NO_SUCH_FILE — 那不是"无同名"而是"根本没这个目录"
        when(factory.open(any())).thenReturn(transport);
        when(pathGuard.guard(any(), any(), anyString())).thenReturn("/data");
        when(transport.stat("/data"))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file"));

        BusinessException ex = catchThrowableOfType(
                () -> service.precheck(scope(), "/data", List.of("a.txt"), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
        verify(transport, never()).lstat(anyString());
    }

    @Test
    void targetDirNotDirectory_fails() throws Exception {
        when(factory.open(any())).thenReturn(transport);
        when(pathGuard.guard(any(), any(), anyString())).thenReturn("/data");
        when(transport.stat("/data")).thenReturn(file(10L, Instant.now()));

        BusinessException ex = catchThrowableOfType(
                () -> service.precheck(scope(), "/data", List.of("a.txt"), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        verify(transport, never()).lstat(anyString());
    }

    @Test
    void nameSanitized_beforeProbe() throws Exception {
        // sanitize 必须与上传同口径, 否则预检落点与真实落点不是同一个路径
        stubOpenAndTargetDir();

        UploadPrecheckItem item = service.precheck(scope(), "/data",
                List.of("C:\\Users\\me\\a.txt"), new CanonicalPathRef()).items().get(0);

        assertThat(item.name()).isEqualTo("a.txt");
        verify(transport).lstat("/data/a.txt");
    }

    /**
     * 核心不变量: 探测异常 (权限不足等) 时, <b>预检与上传兜底必须给出同一个结论</b>.
     * <p>
     * 这里模拟"同名文件存在但当前账号无权 lstat" —— 口径是"保守视为不存在"
     * (让真正的写入去失败并透出真实错误). 若哪天有人给其中一处另写一份 try-lstat,
     * 这条用例就会红: 预检报不存在, 上传却抛 FILE_ALREADY_EXISTS.
     */
    @Test
    void probeError_treatedAsAbsent_andUploadUsesSameSemantics() throws Exception {
        stubOpenAndTargetDir();
        doThrow(new SftpException(SftpConstants.SSH_FX_PERMISSION_DENIED, "denied"))
                .when(transport).lstat("/data/x.txt");
        when(uploadWriter.write(any(), any(), anyString())).thenReturn(3L);

        UploadPrecheckItem item = service.precheck(scope(), "/data", List.of("x.txt"),
                new CanonicalPathRef()).items().get(0);
        assertThat(item.exists()).isFalse();

        UploadResult uploaded = service.upload(scope(), "/data", false, "x.txt", 3L,
                new ByteArrayInputStream(new byte[]{1, 2, 3}), new CanonicalPathRef());
        assertThat(uploaded.size()).isEqualTo(3L);
    }

    // ============== helper ==============

    private void stubOpenAndTargetDir() throws Exception {
        when(factory.open(any())).thenReturn(transport);
        when(pathGuard.guard(any(), any(), anyString())).thenReturn("/data");
        when(transport.stat("/data")).thenReturn(directory());
    }

    private FileScope scope() {
        return new FileScope("h1", "a1", "/data", true, ScopeKind.HOST, false,
                new HostIdentity("1.2.3.4", "appuser", 22));
    }

    /**
     * 目录 / 普通文件判定走的是 permissions 的模式位
     * ({@code (perm & 0170000) == 0040000}), 不是 type 字段 — 所以必须 setPermissions.
     */
    private SftpClient.Attributes directory() {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setPermissions(0040755);
        return a;
    }

    private SftpClient.Attributes file(long size, Instant mtime) {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setPermissions(0100644);
        a.setSize(size);
        a.setModifyTime(FileTime.from(mtime));
        return a;
    }
}
