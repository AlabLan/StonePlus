package io.github.alablan.stoneplus.file.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.audit.FileAuditService;
import io.github.alablan.stoneplus.file.audit.FileOperation;
import io.github.alablan.stoneplus.file.dto.ChmodRequest;
import io.github.alablan.stoneplus.file.dto.CopyMoveRequest;
import io.github.alablan.stoneplus.file.dto.DeleteExecuteRequest;
import io.github.alablan.stoneplus.file.dto.DeletePreviewRequest;
import io.github.alablan.stoneplus.file.dto.DeletePreviewResponse;
import io.github.alablan.stoneplus.file.dto.DeleteResult;
import io.github.alablan.stoneplus.file.dto.DownloadTicketResponse;
import io.github.alablan.stoneplus.file.dto.FileEntry;
import io.github.alablan.stoneplus.file.dto.FileListResponse;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.FileScopeResponse;
import io.github.alablan.stoneplus.file.dto.MkdirRequest;
import io.github.alablan.stoneplus.file.dto.PreviewResponse;
import io.github.alablan.stoneplus.file.dto.RenameRequest;
import io.github.alablan.stoneplus.file.dto.SaveContentRequest;
import io.github.alablan.stoneplus.file.dto.SaveContentResponse;
import io.github.alablan.stoneplus.file.dto.TailResponse;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckRequest;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckResponse;
import io.github.alablan.stoneplus.file.dto.UploadResult;
import io.github.alablan.stoneplus.file.service.FileBrowserService;
import io.github.alablan.stoneplus.file.service.CanonicalPathRef;
import io.github.alablan.stoneplus.file.service.FileDeleteService;
import io.github.alablan.stoneplus.file.service.FileDownloadTicketService;
import io.github.alablan.stoneplus.file.service.FileScopeResolver;
import io.github.alablan.stoneplus.file.service.FileTailService;
import io.github.alablan.stoneplus.file.service.FileWriteService;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 文件管理 Controller — 全部同步 (单主机交互语义, 用户等结果看结果,
 * 与 systemd status-sync / process test-patterns 同类; 塞 task 系统是反模式, SPEC §0.1).
 * <p>
 * 鉴权: 类级 {@code @RequiresPermission("file:view")}, 写方法按 file:upload/file:edit/file:download 方法级拆分 (种子矩阵下 GUEST 被拒), 与 process/systemd 对齐.
 * 例外: {@code GET /files/download} 走一次性票据 (浏览器原生下载无法带 header), AuthFilter 票据分支建上下文.
 * <p>
 * 审计: 每个端点一次请求一条记录 (LIST 也记), 成败皆记 — 见 FileAuditService.
 *
 * @author Yanglf
 */
@Slf4j
@Tag(name = "文件管理")
@RestController
@RequestMapping("/files")
@RequiredArgsConstructor
@RequiresPermission("file:view")
public class FileController {

    private final FileScopeResolver scopeResolver;
    private final FileBrowserService browserService;
    private final FileTailService tailService;
    private final FileWriteService writeService;
    private final FileDeleteService deleteService;
    private final FileDownloadTicketService ticketService;
    private final FileAuditService auditService;
    private final PathGuard pathGuard;
    private final RemoteFileTransportFactory transportFactory;
    private final StonePlusProperties properties;

    // ============== 入口 / 浏览 / 预览 ==============

    @Operation(summary = "解析入口根目录")
    @GetMapping("/scope")
    public Result<FileScopeResponse> scope(@RequestParam String hostId,
                                           @RequestParam String accountId,
                                           @RequestParam String scope,
                                           @RequestParam(required = false) String scopeId) {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        return Result.ok(new FileScopeResponse(fs.root(), fs.allowEscape(), fs.kind(), fs.homeUnresolved()));
    }

    @Operation(summary = "列目录 (含属性与可读写预判定)")
    @GetMapping("/list")
    public Result<FileListResponse> list(@RequestParam String hostId,
                                         @RequestParam String accountId,
                                         @RequestParam String scope,
                                         @RequestParam(required = false) String scopeId,
                                         @RequestParam String path,
                                         @RequestParam(defaultValue = "false") boolean elevated) {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        requireSudo(fs, elevated);
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.LIST, path, canonical, null, elevated,
                () -> browserService.list(fs, path, canonical, elevated)));
    }

    @Operation(summary = "文本探测 + 内容 (intent=preview|edit; elevated=true 走 sudo 高权限读取)")
    @GetMapping("/preview")
    public Result<PreviewResponse> preview(@RequestParam String hostId,
                                           @RequestParam String accountId,
                                           @RequestParam String scope,
                                           @RequestParam(required = false) String scopeId,
                                           @RequestParam String path,
                                           @RequestParam(defaultValue = "preview") String intent,
                                           @RequestParam(defaultValue = "false") boolean elevated) {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        requireSudo(fs, elevated);
        boolean editIntent = "edit".equalsIgnoreCase(intent);
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.PREVIEW, path, canonical, null, elevated,
                () -> browserService.preview(fs, path, editIntent, canonical, elevated)));
    }

    /**
     * 大日志末尾快照 (PROPOSAL_FILE_TAIL §9, 融合版一期) — 只看末尾, 手动刷新.
     * <p>
     * 与 preview 的分工: preview 读开头 (编辑入口, 带 CAS 基线), 本端点读尾部
     * (纯只读, 不算 md5 — 10GB 的 md5sum 是远端全文件扫描). 响应里的
     * {@code cursor} 是二期增量跟进的续读点, 一期前端只展示不回传.
     */
    @Operation(summary = "大日志末尾快照 (只读, 手动刷新; elevated=true 走 sudo 高权限读取)")
    @GetMapping("/tail")
    public Result<TailResponse> tail(@RequestParam String hostId,
                                     @RequestParam String accountId,
                                     @RequestParam String scope,
                                     @RequestParam(required = false) String scopeId,
                                     @RequestParam String path,
                                     @RequestParam(defaultValue = "false") boolean elevated) {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        requireSudo(fs, elevated);
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.TAIL, path, canonical, null, elevated,
                () -> tailService.tail(fs, path, canonical, elevated)));
    }

    // ============== 下载 (一次性票据) ==============

    @Operation(summary = "换一次性下载票据 (正常 header 鉴权, 服务端跑 PathGuard)")
    @GetMapping("/download-ticket")
    @RequiresPermission("file:download")
    public Result<DownloadTicketResponse> downloadTicket(@RequestParam String hostId,
                                                         @RequestParam String accountId,
                                                         @RequestParam String scope,
                                                         @RequestParam(required = false) String scopeId,
                                                         @RequestParam String path) throws IOException {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        var user = io.github.alablan.stoneplus.auth.SecurityContext.get();
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        // 票据签发前 PathGuard + stat 必须已跑完 — 载荷是服务端校验过的值 (SPEC §4.2.2)
        try (RemoteFileTransport transport = transportFactory.open(fs.identity())) {
            String canonical = pathGuardCanary(transport, fs, path);
            SftpClient.Attributes attrs = transport.stat(canonical);
            if (attrs.isDirectory()) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID, "目录不支持下载, 请使用终端打包后下载");
            }
            String filename = canonical.substring(canonical.lastIndexOf('/') + 1);
            FileDownloadTicketService.DownloadClaim claim = ticketService.issue(
                    fs, canonical, filename, attrs.getSize(), user);
            int ttl = (int) properties.getFile().getDownloadTicketTtl().getSeconds();
            return Result.ok(new DownloadTicketResponse(claim.ticket(), ttl, filename));
        }
    }

    /**
     * 票据下载 — 浏览器原生下载槽接管进度 (不自建进度条, SPEC §4.2.1).
     * 两个硬要求: 显式 Content-Length (原生百分比依赖它) + 流式转发不缓冲 (否则进度条"卡 0% 后跳 100%").
     */
    @Operation(summary = "票据下载 (query ticket 鉴权, 原生下载槽)")
    @GetMapping("/download")
    @RequiresPermission("file:download")
    public void download(@RequestParam("ticket") String ticket, HttpServletResponse response) throws IOException {
        FileDownloadTicketService.DownloadClaim claim = ticketService.claim(ticket);
        if (claim == null) {
            // 票据无效 / 过期 / 已使用 — 真实 401, 不给 JSON 包装 (浏览器导航场景)
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "下载票据无效或已过期");
            return;
        }
        FileScope fs = claim.scope();
        long affected;
        try (RemoteFileTransport transport = transportFactory.open(fs.identity())) {
            String canonical = pathGuardCanary(transport, fs, claim.path());
            SftpClient.Attributes attrs = transport.stat(canonical);
            long size = attrs.getSize();

            response.setContentType("application/octet-stream");
            response.setHeader("Content-Disposition",
                    "attachment; filename*=UTF-8''" + encodeRfc5987(claim.filename()));
            // 硬要求 1: 原生进度条百分比与剩余时间依赖 Content-Length
            response.setContentLengthLong(size);

            affected = 0;
            try (InputStream in = transport.read(canonical, 16 * 1024);
                 OutputStream out = response.getOutputStream()) {
                byte[] buf = new byte[8 * 1024];
                long total = 0;
                int n;
                // 硬要求 2: 流式转发不缓冲
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    total += n;
                    if (total % (256 * 1024) < n) {
                        out.flush();
                    }
                }
                out.flush();
                affected = total;
            }
            auditService.record(FileOperation.DOWNLOAD, fs, canonical, true, null, null, affected);
        } catch (BusinessException e) {
            auditService.record(FileOperation.DOWNLOAD, fs, claim.path(), false,
                    String.valueOf(e.getCode()), e.getMessage(), null);
            if (!response.isCommitted()) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND, e.getMessage());
            }
        } catch (Exception e) {
            auditService.record(FileOperation.DOWNLOAD, fs, claim.path(), false,
                    String.valueOf(ResultCode.INTERNAL_ERROR.getCode()), e.getMessage(), null);
            if (!response.isCommitted()) {
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "下载失败");
            }
        }
    }

    // ============== 上传 ==============

    /**
     * 上传前同名预检 — <b>只提交文件名, 不提交内容</b> (SPEC §4.3.7).
     * <p>
     * 为什么必须是独立端点而不是塞进 upload: HTTP 无法"发一半 body 停下来问用户是否覆盖",
     * 所以"传前探测 → 用户决定 → 再传"只能拆成两个请求。
     * <p>
     * 语义边界: 预检是<b>优化不是门槛</b> —— 前端拿不到结论 (预检失败/超时) 时应降级为直接上传,
     * 让本端点下方的 {@code upload} 里那层 exists 预判兜底。
     */
    @Operation(summary = "上传前同名预检 (只发文件名, 一次 SSH 连接批量探测)")
    @PostMapping("/upload-precheck")
    @RequiresPermission("file:upload")
    public Result<UploadPrecheckResponse> uploadPrecheck(@RequestBody @Valid UploadPrecheckRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.PRECHECK, req.targetDir(), canonical, null,
                () -> writeService.precheck(fs, req.targetDir(), req.names(), canonical)));
    }

    @Operation(summary = "单文件上传 (multipart; 前端 3 并发限流, 每个文件一次请求)")
    @PostMapping("/upload")
    @RequiresPermission("file:upload")
    public Result<UploadResult> upload(@RequestParam String hostId,
                                       @RequestParam String accountId,
                                       @RequestParam String scope,
                                       @RequestParam(required = false) String scopeId,
                                       @RequestParam String targetDir,
                                       @RequestParam(defaultValue = "false") boolean overwrite,
                                       @RequestParam("file") MultipartFile file) {
        FileScope fs = scopeResolver.resolve(hostId, accountId, scope, scopeId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "上传文件为空");
        }
        CanonicalPathRef canonical = new CanonicalPathRef();
        try {
            UploadResult result = audited(fs, FileOperation.UPLOAD, targetDir, canonical,
                    UploadResult::size,
                    () -> {
                        try {
                            return writeService.upload(fs, targetDir, overwrite,
                                    file.getOriginalFilename(), file.getSize(), file.getInputStream(), canonical);
                        } catch (IOException e) {
                            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED, "读取上传内容失败");
                        }
                    });
            return Result.ok(result);
        } catch (BusinessException e) {
            throw e;
        }
    }

    // ============== 编辑 / 变更 ==============

    @Operation(summary = "保存编辑 (带 baselineMd5 的 CAS; elevated=true 走 sudo 高权限写入)")
    @PutMapping("/content")
    @RequiresPermission("file:edit")
    public Result<SaveContentResponse> saveContent(@RequestBody @Valid SaveContentRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        requireSudo(fs, req.elevated());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.EDIT_SAVE, req.path(), canonical, SaveContentResponse::size,
                req.elevated(), () -> writeService.saveContent(fs, req, canonical)));
    }

    @Operation(summary = "新建目录")
    @PostMapping("/mkdir")
    @RequiresPermission("file:edit")
    public Result<String> mkdir(@RequestBody @Valid MkdirRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.MKDIR, req.parent() + "/" + req.name(), canonical, null,
                () -> writeService.mkdir(fs, req, canonical)));
    }

    @Operation(summary = "重命名 (不改层级)")
    @PostMapping("/rename")
    @RequiresPermission("file:edit")
    public Result<String> rename(@RequestBody @Valid RenameRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.RENAME, req.path(), canonical, null,
                () -> writeService.rename(fs, req, canonical)));
    }

    @Operation(summary = "权限变更 (8 进制; chown 不支持)")
    @PostMapping("/chmod")
    @RequiresPermission("file:edit")
    public Result<String> chmod(@RequestBody @Valid ChmodRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.CHMOD, req.path(), canonical, null,
                () -> writeService.chmod(fs, req, canonical)));
    }

    // ============== 复制 / 移动 ==============

    /**
     * 复制 / 移动共用一个请求形状 (见 {@link CopyMoveRequest}), 差别只在远端命令
     * ({@code cp -a -f} / {@code mv -f}).
     * <p>
     * <b>审计 path 记源</b> —— 与 rename 同口径, "操作对象"是源; 目标落点由响应返回给前端回显
     * (FileWriteService#transfer 不回填 canonicalRef, 正是为了让 audited() 取到源路径).
     * <p>
     * 这是<b>同步端点且没有进度可报</b>的组合: 源目录条目数超阈值由后端拒绝 (引导走终端),
     * 调用侧同时把 axios timeout 关掉 (见 api/file.ts) —— 否则大目录会被 30s 判成"假失败",
     * 用户重试就变成两个 cp 同时写同一棵目录树.
     */
    @Operation(summary = "复制到指定目录 (文件或目录, 可改名; 目标占用需 overwrite)")
    @PostMapping("/copy")
    @RequiresPermission("file:edit")
    public Result<String> copy(@RequestBody @Valid CopyMoveRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.COPY, req.path(), canonical, null,
                () -> writeService.copy(fs, req, canonical)));
    }

    @Operation(summary = "移动到指定目录 (文件或目录, 可改名; 目标占用需 overwrite)")
    @PostMapping("/move")
    @RequiresPermission("file:edit")
    public Result<String> move(@RequestBody @Valid CopyMoveRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.MOVE, req.path(), canonical, null,
                () -> writeService.move(fs, req, canonical)));
    }

    // ============== 删除 (两阶段) ==============

    @Operation(summary = "递归删除预览清单 (只用于展示, 执行时重新遍历)")
    @PostMapping("/delete-preview")
    @RequiresPermission("file:edit")
    public Result<DeletePreviewResponse> deletePreview(@RequestBody @Valid DeletePreviewRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.PREVIEW, req.path(), canonical, null,
                () -> deleteService.preview(fs, req.path(), canonical)));
    }

    @Operation(summary = "执行删除 (body 带 confirm=「删除」; 重新遍历校验防 TOCTOU)")
    @DeleteMapping
    @RequiresPermission("file:edit")
    public Result<DeleteResult> delete(@RequestBody @Valid DeleteExecuteRequest req) {
        FileScope fs = scopeResolver.resolve(req.hostId(), req.accountId(), req.scope(), req.scopeId());
        CanonicalPathRef canonical = new CanonicalPathRef();
        return Result.ok(audited(fs, FileOperation.DELETE, req.path(), canonical, r -> (long) r.deletedCount(),
                () -> deleteService.delete(fs, req.path(), req.confirm(), canonical)));
    }

    // ============== 内部 ==============

    private String pathGuardCanary(RemoteFileTransport transport, FileScope fs, String path) {
        return pathGuard.guard(transport, fs, path);
    }

    /**
     * 审计包装: 成败皆记, 失败透传业务异常.
     * <p>
     * path 三要素取值 (SPEC §9.2): 成功记 {@code canonicalRef} 回填的 canonical 路径
     * (用 {@code ..} / 软链路径操作时审计仍是真实落点); 失败时 canonical 未知, 记请求原始 path.
     */
    private <T> T audited(FileScope fs, FileOperation op, String requestedPath,
                          CanonicalPathRef canonicalRef,
                          Function<T, Long> affectedOnSuccess, Supplier<T> action) {
        return audited(fs, op, requestedPath, canonicalRef, affectedOnSuccess, false, action);
    }

    /**
     * 审计包装 (带 elevated 标记) — 高权限操作必须单独留痕: 这类记录的 {@code ssh_username}
     * 仍是登录账号名, 不标 elevated 就答不出"谁用 root 身份动过这个文件" (V17 列).
     * <p>
     * <b>失败也要如实记</b>: "提权被拒"与"提权后操作失败"是两条不同的痕迹.
     */
    private <T> T audited(FileScope fs, FileOperation op, String requestedPath,
                          CanonicalPathRef canonicalRef, Function<T, Long> affectedOnSuccess,
                          boolean elevated, Supplier<T> action) {
        try {
            T result = action.get();
            String auditPath = canonicalRef.get() != null ? canonicalRef.get() : requestedPath;
            // SPEC §11.1.1 P0: EDIT_SAVE 成功时, 计算本次保存前的 5 分钟窗口冲突数
            // (用 canonical 计数 — 软链路径打开 / canonical 路径保存统计到同一文件)
            int conflictCount = (op == FileOperation.EDIT_SAVE) ? countRecentEdits(fs, auditPath) : 0;
            auditService.record(op, fs, auditPath, true, null, null,
                    affectedOnSuccess == null ? null : affectedOnSuccess.apply(result),
                    conflictCount, elevated);
            return result;
        } catch (BusinessException e) {
            auditService.record(op, fs, requestedPath, false, String.valueOf(e.getCode()),
                    e.getMessage(), null, 0, elevated);
            throw e;
        } catch (RuntimeException e) {
            auditService.record(op, fs, requestedPath, false,
                    String.valueOf(ResultCode.INTERNAL_ERROR.getCode()), e.getMessage(), null, 0, elevated);
            throw e;
        }
    }

    /**
     * 高权限请求的兜底拦截 (V13.5) — <b>不信任前端传来的 elevated 标记</b>.
     * <p>
     * 每次请求都按 {@code host_account.account_type} 独立复核 (判定口径与 systemd 的
     * {@code SYSTEMD_ACCOUNT_NO_PRIVILEGE}(30_093) 完全一致): NORMAL 账号直接拒绝,
     * 连远端都不去连 —— 前端置灰只是体验, 这里才是门槛.
     * <p>
     * 复核点选在 Controller 而不是 Service: ① 未通过的请求不产生 SSH 连接;
     * ② 用户看到的是干净的权限文案, 而不是"连上主机后失败了一半"的结果.
     * Service 侧还有第二层 (FileIoFactory → SudoSessionFactory), 双保险.
     */
    private void requireSudo(FileScope fs, boolean elevated) {
        if (elevated && !fs.sudoCapable()) {
            throw new BusinessException(ResultCode.FILE_NO_SUDO_PRIVILEGE,
                    "账号 " + fs.identity().user() + " 的账号类型为 NORMAL, 无 sudo/root 权限, "
                            + "不可使用高权限文件操作 (请在 SSH 账号清单中核对账号类型)");
        }
    }

    /**
     * 5 分钟窗口内, 同一 host+account+path 成功 EDIT_SAVE 次数 (SPEC §11.1.1 P0).
     * <p>
     * 失败由 FileAuditService.countRecentEdits 兜底退 0, 不阻塞保存.
     */
    private int countRecentEdits(FileScope fs, String path) {
        return auditService.countRecentEdits(fs.hostId(), fs.accountId(), path, 5);
    }

    private String encodeRfc5987(String filename) {
        return URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
