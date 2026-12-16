package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.CopyMoveRequest;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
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

import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FileWriteService#copy} / {@link FileWriteService#move} 单测 — mock factory / transport, 不连真机.
 * <p>
 * 锁定的东西:
 * <ol>
 *   <li><b>命令字面量</b> — {@code cp -a -f -- 'src' 'dst'} / {@code mv -f -- 'src' 'dst'}, 且路径必须
 *       真的被 {@code ShellQuote} 包住 (含空格的路径裸奔会让远端 shell 把一个参数拆成两个)</li>
 *   <li><b>各条拒绝分支</b> — 源=目标 / 目录进自己子目录 / 目标被占 / 同名项是目录 / 超条目阈值,
 *       每条都要求"拒绝时没有执行过任何变更命令"</li>
 *   <li><b>探测失败必须放行</b> — 条目计数是"提前告知会很久"的优化而不是安全门槛
 *       (与上传预检同一条理念), 这条最容易被后来者顺手改成"拒绝", 所以专门锁住</li>
 *   <li><b>审计口径</b> — canonicalRef 停在源路径 (与 rename 一致), 否则审计会全记到目标上</li>
 * </ol>
 * <p>
 * 打桩约定 (两条都是踩过的坑):
 * <ul>
 *   <li>MockitoExtension 默认 STRICT_STUBS —— <b>多打一个没被用到的桩, 用例就失败</b>,
 *       所以这里从不预置"大礼包"桩: 需要 exec 的用例显式打, 断言"没执行过"的用例干脆不打.</li>
 *   <li>计数命令与变更命令<b>共用一个 exec 桩按命令内容分流</b> —— 若分成两个桩,
 *       {@code anyString()} 那个会覆盖掉 {@code contains("wc -l")} 那个, 计数结果静默变空.</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class FileWriteServiceCopyMoveTest {

    @Mock
    private RemoteFileTransportFactory factory;
    @Mock
    private PathGuard pathGuard;
    @Mock
    private MultipartStreamingUploadWriter uploadWriter;
    @Mock
    private RemoteFileTransport transport;
    /** V13.5: 编辑保存按请求选通道; 本测试类只覆盖复制 / 移动 (exec 路径), 故桩为空 */
    @Mock
    private FileIoFactory fileIoFactory;

    private FileWriteService service;

    @BeforeEach
    void setUp() {
        service = new FileWriteService(factory, pathGuard, uploadWriter, new StonePlusProperties(),
                fileIoFactory);
    }

    // ============== 命令字面量 ==============

    @Test
    void copy_executesCpWithQuotedAbsolutePaths() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();

        String target = service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/a.txt");
        verify(transport).exec(eq("cp -a -f -- '/src/a.txt' '/dst/a.txt'"), any());
    }

    @Test
    void move_executesMvWithQuotedAbsolutePaths() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();

        String target = service.move(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/a.txt");
        verify(transport).exec(eq("mv -f -- '/src/a.txt' '/dst/a.txt'"), any());
    }

    /**
     * 路径里的空格必须被 ShellQuote 关进引号 —— 否则远端 shell 会把它拆成两个参数,
     * 复制到完全不同的位置 ({@code foo'; rm -rf /; echo '} 这类注入是同一根因).
     */
    @Test
    void pathsAreQuoted_evenWithSpaces() throws Exception {
        stubStats("/src/my file.txt", false, "/dst dir");
        stubExecAllOk();

        service.copy(scope(), req("/src/my file.txt", "/dst dir", null, false), new CanonicalPathRef());

        verify(transport).exec(eq("cp -a -f -- '/src/my file.txt' '/dst dir/my file.txt'"), any());
    }

    // ============== 目标名称 ==============

    @Test
    void newName_usedForTarget() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();

        String target = service.move(scope(), req("/src/a.txt", "/dst", "b.txt", false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/b.txt");
        verify(transport).exec(eq("mv -f -- '/src/a.txt' '/dst/b.txt'"), any());
    }

    @Test
    void blankNewName_fallsBackToSourceName() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();

        String target = service.copy(scope(), req("/src/a.txt", "/dst", "   ", false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/a.txt");
    }

    /** 目标名称含路径分隔符在**任何远端交互之前**就该被拒 (与 mkdir / rename 同一把尺子) */
    @Test
    void newNameWithSeparator_rejectedBeforeAnyRemoteCommand() {
        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", "sub/b.txt", false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        verify(factory, never()).open(any());
    }

    // ============== 自反 / 自嵌套 ==============

    @Test
    void sameSourceAndTarget_rejected() throws Exception {
        stubStats("/src/a.txt", false, "/src");

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/src", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        assertThat(ex.getMessage()).contains("源与目标位置相同");
        verify(transport, never()).exec(anyString(), any());
    }

    /** 目录往自己子目录里复制若不拦, cp 会一路复制自己直到写满磁盘 */
    @Test
    void directoryIntoItsOwnSubdirectory_rejected() throws Exception {
        stubStats("/src/dir", true, "/src/dir/sub");

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/dir", "/src/dir/sub", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        assertThat(ex.getMessage()).contains("自己的子目录");
        verify(transport, never()).exec(anyString(), any());
    }

    // ============== 目标占用 ==============

    @Test
    void existingFileWithoutOverwrite_rejected() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        when(transport.lstat("/dst/a.txt")).thenReturn(file());

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_ALREADY_EXISTS.getCode());
        assertThat(ex.getMessage()).contains("已存在同名文件");
        verify(transport, never()).exec(anyString(), any());
    }

    @Test
    void existingFileWithOverwrite_proceeds() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();
        when(transport.lstat("/dst/a.txt")).thenReturn(file());

        String target = service.copy(scope(), req("/src/a.txt", "/dst", null, true), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/a.txt");
        verify(transport).exec(eq("cp -a -f -- '/src/a.txt' '/dst/a.txt'"), any());
    }

    /**
     * 同名项是目录时**无论 overwrite 都不许覆盖**: cp / mv 遇到已存在目录会把源"塞进去"
     * (落点变成 {@code /dst/a.txt/a.txt}), 语义必然让用户误解 —— 对齐上传 V13.3 的既定规则.
     */
    @Test
    void existingDirectory_rejectedEvenWithOverwrite() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        when(transport.lstat("/dst/a.txt")).thenReturn(directory());

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", null, true), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_ALREADY_EXISTS.getCode());
        assertThat(ex.getMessage()).contains("已存在同名目录");
        verify(transport, never()).exec(anyString(), any());
    }

    // ============== 目录条目数阈值 ==============

    @Test
    void directorySource_overEntryLimit_rejectedWithGuidance() throws Exception {
        stubStats("/src/dir", true, "/dst");
        // limit = 2000 → 命令要 head -n 2001; 返回 2001 表示"至少这么多"
        stubExecWithEntryCount("2001");

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/dir", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_OPERATION_FAILED.getCode());
        assertThat(ex.getMessage()).contains("2000").contains("远程终端");
        // 计数命令必须带 -P (不跟随软链, 软链成环时不会陷进去) 与 -xdev (不跨文件系统)
        verify(transport).exec(eq("find -P '/src/dir' -xdev 2>/dev/null | head -n 2001 | wc -l"), any());
        verify(transport, never()).exec(contains("cp -a"), any());
    }

    @Test
    void directorySource_withinLimit_proceeds() throws Exception {
        stubStats("/src/dir", true, "/dst");
        stubExecWithEntryCount("120");

        String target = service.copy(scope(), req("/src/dir", "/dst", null, false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/dir");
        verify(transport).exec(eq("cp -a -f -- '/src/dir' '/dst/dir'"), any());
    }

    /** 源是文件时不该为条目计数多跑一次远端命令 */
    @Test
    void fileSource_neverRunsEntryCount() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();

        service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef());

        verify(transport, never()).exec(contains("wc -l"), any());
    }

    /**
     * <b>核心不变量</b>: 条目计数只是"提前告知会很久"的优化, 不是安全门槛 ——
     * 远端没有 find / 命令被禁时按"放行"处理, 让复制照常发生 (真出问题由 copyMoveTimeout 兜底).
     * 若有人把它改成"探测失败即拒绝", 这条会红.
     */
    @Test
    void entryCountProbeFails_operationStillProceeds() throws Exception {
        stubStats("/src/dir", true, "/dst");
        stubExecWithEntryCount(null);

        String target = service.copy(scope(), req("/src/dir", "/dst", null, false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/dir");
        verify(transport).exec(eq("cp -a -f -- '/src/dir' '/dst/dir'"), any());
    }

    @Test
    void entryCountOutputUnparsable_skipsThresholdAndProceeds() throws Exception {
        stubStats("/src/dir", true, "/dst");
        stubExecWithEntryCount("not-a-number");

        String target = service.move(scope(), req("/src/dir", "/dst", null, false), new CanonicalPathRef());

        assertThat(target).isEqualTo("/dst/dir");
        verify(transport).exec(eq("mv -f -- '/src/dir' '/dst/dir'"), any());
    }

    // ============== 执行失败 ==============

    @Test
    void execNonZero_reportsStderrFirstLine() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        when(transport.exec(anyString(), any())).thenReturn(new RemoteFileTransport.ExecResult(
                1, "", "mv: cannot stat '/src/a.txt': Permission denied\nsecond line\n", false));

        BusinessException ex = catchThrowableOfType(
                () -> service.move(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_OPERATION_FAILED.getCode());
        assertThat(ex.getMessage()).contains("Permission denied").doesNotContain("second line");
    }

    @Test
    void execTimedOut_reportsTimeout() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        when(transport.exec(anyString(), any()))
                .thenReturn(new RemoteFileTransport.ExecResult(null, "", "", true));

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_OPERATION_FAILED.getCode());
        assertThat(ex.getMessage()).contains("超时");
    }

    // ============== 目标目录 ==============

    @Test
    void targetDirIsFile_rejected() throws Exception {
        stubOpen();
        when(transport.stat("/src/a.txt")).thenReturn(file());
        when(transport.stat("/dst")).thenReturn(file());

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_PATH_INVALID.getCode());
        assertThat(ex.getMessage()).contains("不是目录");
        verify(transport, never()).exec(anyString(), any());
    }

    @Test
    void targetDirMissing_reportedAsNotFound() throws Exception {
        stubOpen();
        when(transport.stat("/src/a.txt")).thenReturn(file());
        when(transport.stat("/dst"))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file"));

        BusinessException ex = catchThrowableOfType(
                () -> service.copy(scope(), req("/src/a.txt", "/dst", null, false), new CanonicalPathRef()),
                BusinessException.class);

        assertThat(ex.getCode()).isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
        verify(transport, never()).exec(anyString(), any());
    }

    // ============== 审计口径 ==============

    /**
     * 审计 path 必须停在<b>源</b>路径 (与 rename 同口径: 操作对象是源).
     * 若有人日后在 transfer 里补一句 {@code canonicalRef.set(target)}, 审计就会全记到目标上,
     * "谁把这个文件复制走了"再也查不出来 —— 这条用例专门看住它.
     */
    @Test
    void canonicalRefStaysOnSource_forAudit() throws Exception {
        stubStats("/src/a.txt", false, "/dst");
        stubExecAllOk();
        CanonicalPathRef canonical = new CanonicalPathRef();

        service.move(scope(), req("/src/a.txt", "/dst", "renamed.txt", false), canonical);

        assertThat(canonical.get()).isEqualTo("/src/a.txt");
    }

    // ============== 纯函数 ==============

    @Test
    void failureReason_prefersStderrThenStdoutThenExitCode() {
        assertThat(FileWriteService.failureReason(
                new RemoteFileTransport.ExecResult(1, "out line", "\n\n  err line  \nsecond", false)))
                .isEqualTo("err line");
        assertThat(FileWriteService.failureReason(
                new RemoteFileTransport.ExecResult(1, "out line", "   \n", false)))
                .isEqualTo("out line");
        assertThat(FileWriteService.failureReason(
                new RemoteFileTransport.ExecResult(3, "", "", false)))
                .isEqualTo("远端命令退出码 3");
        assertThat(FileWriteService.failureReason(
                new RemoteFileTransport.ExecResult(null, "", "", true)))
                .isEqualTo("远端命令超时未返回");
    }

    @Test
    void basename_handlesNestedAndRootLevel() {
        assertThat(FileWriteService.basename("/a/b/c.txt")).isEqualTo("c.txt");
        assertThat(FileWriteService.basename("/c.txt")).isEqualTo("c.txt");
        assertThat(FileWriteService.basename("c.txt")).isEqualTo("c.txt");
    }

    // ============== helper ==============

    /**
     * guard 直接回显请求路径 (等价于"已是 canonical"), 于是源与目标目录都能用真实字符串打桩.
     * 这两个是唯一"通用"的桩 —— 任何走到远端交互的用例都会用到它们.
     */
    private void stubOpen() throws Exception {
        when(factory.open(any())).thenReturn(transport);
        when(pathGuard.guard(any(), any(), anyString())).thenAnswer(inv -> inv.getArgument(2));
    }

    /** 源 + 目标目录的存在性. <b>不碰 exec</b> —— 需要 exec 的用例各自打, 免得 STRICT_STUBS 报未使用 */
    private void stubStats(String sourcePath, boolean sourceIsDir, String targetDir) throws Exception {
        stubOpen();
        when(transport.stat(sourcePath)).thenReturn(sourceIsDir ? directory() : file());
        when(transport.stat(targetDir)).thenReturn(directory());
    }

    /** 远端命令一律成功 (计数输出为空 → 解析失败即放行, 不影响变更命令) */
    private void stubExecAllOk() throws Exception {
        when(transport.exec(anyString(), any())).thenReturn(ok(""));
    }

    /**
     * 计数命令返回给定值, 其余命令成功; {@code countReply == null} 表示计数命令本身失败.
     * <p>
     * 刻意只打<b>一个</b> exec 桩按命令内容分流: 若同时存在 {@code anyString()} 与
     * {@code contains("wc -l")} 两个桩, 后者的匹配会被前者覆盖, 计数静默变空.
     */
    private void stubExecWithEntryCount(String countReply) throws Exception {
        when(transport.exec(anyString(), any())).thenAnswer(inv -> {
            String command = inv.getArgument(0);
            if (!command.contains("wc -l")) {
                return ok("");
            }
            if (countReply == null) {
                throw new SftpException(SftpConstants.SSH_FX_FAILURE, "find not found");
            }
            return ok(countReply);
        });
    }

    private CopyMoveRequest req(String path, String targetDir, String newName, boolean overwrite) {
        return new CopyMoveRequest("h1", "a1", "HOST", null, path, targetDir, newName, overwrite);
    }

    private FileScope scope() {
        return new FileScope("h1", "a1", "/", true, ScopeKind.HOST, false,
                new HostIdentity("1.2.3.4", "appuser", 22));
    }

    private RemoteFileTransport.ExecResult ok(String stdout) {
        return new RemoteFileTransport.ExecResult(0, stdout, "", false);
    }

    /** 目录 / 普通文件判定走 permissions 的模式位 ({@code (perm & 0170000) == 0040000}), 不是 type 字段 */
    private SftpClient.Attributes directory() {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setPermissions(0040755);
        return a;
    }

    private SftpClient.Attributes file() {
        SftpClient.Attributes a = new SftpClient.Attributes();
        a.setPermissions(0100644);
        a.setSize(10L);
        a.setModifyTime(FileTime.from(Instant.parse("2026-09-16T04:00:00Z")));
        return a;
    }
}
