package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.ChmodRequest;
import io.github.alablan.stoneplus.file.dto.CopyMoveRequest;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.MkdirRequest;
import io.github.alablan.stoneplus.file.dto.RenameRequest;
import io.github.alablan.stoneplus.file.dto.SaveContentRequest;
import io.github.alablan.stoneplus.file.dto.SaveContentResponse;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckItem;
import io.github.alablan.stoneplus.file.dto.UploadPrecheckResponse;
import io.github.alablan.stoneplus.file.dto.UploadResult;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.FileIoFactory;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import io.github.alablan.stoneplus.file.transport.MultipartStreamingUploadWriter;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.file.transport.StreamingUploadWriter;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 文件写服务 — 上传 / 编辑保存 (CAS) / 新建目录 / 重命名 / 权限变更
 * (SPEC_FILE_MANAGEMENT §4.3 / §4.4 / §4.5 / §4.6).
 * <p>
 * 编辑保存的三条不可协商约束:
 * <ol>
 *     <li>{@code Write|Create|Truncate} 覆盖写 — "删了重建"会静默改属主与权限</li>
 *     <li>md5 基线校验 — 否则多人编辑后保存者静默覆盖前者</li>
 *     <li>按探测编码回写 — GBK 文件被 UTF-8 重写 = 静默损坏</li>
 * </ol>
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class FileWriteService {

    private final RemoteFileTransportFactory transportFactory;
    private final PathGuard pathGuard;
    private final StreamingUploadWriter uploadWriter;
    private final StonePlusProperties properties;
    /** 普通 SFTP / sudo 高权限两条通道的开关 (V13.5) — 编辑保存按请求选通道 */
    private final FileIoFactory fileIoFactory;

    public FileWriteService(RemoteFileTransportFactory transportFactory,
                            PathGuard pathGuard,
                            MultipartStreamingUploadWriter uploadWriter,
                            StonePlusProperties properties,
                            FileIoFactory fileIoFactory) {
        this.transportFactory = transportFactory;
        this.pathGuard = pathGuard;
        this.uploadWriter = uploadWriter;
        this.properties = properties;
        this.fileIoFactory = fileIoFactory;
    }

    // ============== 上传 ==============

    /**
     * 单文件上传 (multipart, SPEC §4.3.2).
     * 业务校验 → sanitize → PathGuard → 覆盖预判 → 流式写入.
     * <p>
     * canonicalRef: 先回填目标目录 canonical, 算出最终落点后覆盖回填完整目标路径.
     */
    public UploadResult upload(FileScope scope, String targetDir, boolean overwrite,
                               String originalFilename, long declaredSize, java.io.InputStream content,
                               CanonicalPathRef canonicalRef) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "上传文件名为空");
        }
        if (declaredSize > properties.getFile().getMaxUploadBytes()) {
            throw new BusinessException(ResultCode.FILE_TOO_LARGE,
                    "文件过大 (上限 " + humanBytes(properties.getFile().getMaxUploadBytes()) + "), 请使用专业传输工具");
        }
        String name = sanitizeFilename(originalFilename);
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String dirCanonical = pathGuard.guard(transport, scope, targetDir);
            canonicalRef.set(dirCanonical);
            SftpClient.Attributes dirAttrs;
            try {
                dirAttrs = transport.stat(dirCanonical);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "写入", transport.username(), dirCanonical);
            }
            if (!dirAttrs.isDirectory()) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID, "目标目录不是目录: " + dirCanonical);
            }
            String targetPath = FileBrowserService.joinPath(dirCanonical, name);
            // 审计 path 用最终落点 (目录 canonical + sanitize 后文件名), 而非请求原始 targetDir
            canonicalRef.set(targetPath);

            // overwrite 预判: false 且已存在 → 直接拒绝 (静默覆盖生产文件是事故)
            if (!overwrite && exists(transport, targetPath)) {
                throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS,
                        "同名文件已存在: " + name + " (勾选覆盖后重试, 或先重命名)");
            }

            long written;
            try {
                written = uploadWriter.write(content, transport, targetPath);
            } catch (SftpException e) {
                throw FileErrorTranslator.translate(e, "写入", transport.username(), targetPath);
            } catch (IOException e) {
                throw FileErrorTranslator.translate(e, "写入", transport.username(), targetPath);
            }

            String md5;
            try {
                md5 = transport.md5(targetPath, probeTimeout());
            } catch (Exception e) {
                md5 = null;
            }
            log.info("[file] 上传完成: {} ({} bytes) → {}@{}", name, written,
                    transport.username(), scope.identity().ip());
            return new UploadResult(name, targetPath, written, md5);
        }
    }

    /**
     * 上传前同名预检 — 一次 SSH 连接批量探测 (SPEC §4.3.7).
     * <p>
     * <b>与 {@link #upload} 共用同一份存在性判定 ({@link #lstatOrNull})</b>:
     * 若两处口径不同, 会出现"预检说不存在、上传说存在"的自相矛盾体验 ——
     * 这是结构性要求, 不是"尽量保持一致"。
     * <p>
     * <b>必须先 stat 目标目录</b>: 目录不存在时对子路径 lstat 会拿到 {@code SSH_FX_NO_SUCH_FILE},
     * 那不是"同名检查通过"而是"根本没这个目录" —— 提前报错, 好过让用户传完 1GB 才失败。
     * <p>
     * 只读操作, 不写任何东西; 结论按请求 names 同序返回。
     */
    public UploadPrecheckResponse precheck(FileScope scope, String targetDir, List<String> names,
                                           CanonicalPathRef canonicalRef) {
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String dirCanonical = pathGuard.guard(transport, scope, targetDir);
            canonicalRef.set(dirCanonical);
            SftpClient.Attributes dirAttrs;
            try {
                dirAttrs = transport.stat(dirCanonical);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "写入", transport.username(), dirCanonical);
            }
            if (!dirAttrs.isDirectory()) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID, "目标目录不是目录: " + dirCanonical);
            }

            List<UploadPrecheckItem> items = new ArrayList<>(names.size());
            for (String raw : names) {
                // sanitize 与上传同口径 —— 否则 "a/../b.txt" 之类的请求值会预检到与落点不同的路径
                String name = sanitizeFilename(raw);
                String targetPath = FileBrowserService.joinPath(dirCanonical, name);
                SftpClient.Attributes attrs = lstatOrNull(transport, targetPath);
                if (attrs == null) {
                    items.add(UploadPrecheckItem.absent(name));
                } else {
                    items.add(new UploadPrecheckItem(name, true, attrs.isDirectory(), attrs.getSize(),
                            attrs.getModifyTime() == null ? null : attrs.getModifyTime().toInstant()));
                }
            }
            log.debug("[file] 预检完成: {} 个文件名 → {}@{} (命中 {} 个)",
                    names.size(), transport.username(), scope.identity().ip(),
                    items.stream().filter(UploadPrecheckItem::exists).count());
            return new UploadPrecheckResponse(dirCanonical, items);
        }
    }

    // ============== 编辑保存 (CAS) ==============

    /**
     * 保存编辑内容 — CAS 基线校验 + 按探测编码回写 (SPEC §4.6 步骤 ⑤).
     * <p>
     * V13.5: 通道差异收敛在 {@link FileIo} (SFTP 原地覆盖 / sudo 经临时文件中转).
     * <b>三条不可协商约束在两条通道上完全一致</b>: 原地截断覆盖 (保 inode / 属主 / 权限位)、
     * md5 基线 CAS、按探测编码回写 —— 高权限不是"绕过校验的通道", 只是"换了个身份写".
     */
    public SaveContentResponse saveContent(FileScope scope, SaveContentRequest req, CanonicalPathRef canonicalRef) {
        try (FileIo io = fileIoFactory.open(scope, req.elevated())) {
            String canonical = io.canonical(req.path());
            canonicalRef.set(canonical);
            RemoteFileStat stat = io.stat(canonical);
            if (!stat.regularFile()) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "目标不是普通文件, 已阻止保存: " + canonical);
            }

            // b. md5 基线校验 — md5sum 不可用也必须拒绝 (放弃 CAS = 放弃防覆盖)
            String currentMd5 = io.md5(canonical);
            if (currentMd5 == null) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "无法校验远端文件状态 (md5sum 不可用), 已阻止保存以避免覆盖他人修改");
            }
            // P0-1 (Review §): baselineMd5 必填 — 缺失即拒绝, 不允许"无法 CAS 就直接保存"的退化路径.
            // @NotBlank 注解应已挡在 Controller 之前; 这里是防御性兜底, 防注解被绕过 (例如
            // 手工 curl 传空字符串绕过 Bean Validation 链). 语义复用 30_118 (冲突 = 不能保存)
            // 因为客户端处理一致: 都需要"刷新打开, 重新拿 md5 后再保存".
            if (req.baselineMd5() == null || req.baselineMd5().isBlank()) {
                throw new BusinessException(ResultCode.FILE_CONTENT_CONFLICT,
                        "未提供 baselineMd5, 已阻止保存以避免覆盖他人修改 "
                                + "(必须先用 GET /files/preview 打开文件拿到 md5 后再保存)");
            }
            if (!req.baselineMd5().equalsIgnoreCase(currentMd5)) {
                throw new BusinessException(ResultCode.FILE_CONTENT_CONFLICT,
                        "文件自打开后已被修改, 请刷新后重试 (远端当前 md5: " + currentMd5 + ")");
            }

            byte[] bytes = encodeForWrite(req.content(), req.encoding(), req.lineEnding());
            io.overwrite(canonical, bytes);

            String newMd5 = io.md5(canonical);
            return new SaveContentResponse(newMd5, bytes.length);
        }
    }

    // ============== 新建目录 / 重命名 / 权限 ==============

    public String mkdir(FileScope scope, MkdirRequest req, CanonicalPathRef canonicalRef) {
        String name = requireSafeName(req.name(), "目录名");
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String parentCanonical = pathGuard.guard(transport, scope, req.parent());
            canonicalRef.set(parentCanonical);
            String targetPath = FileBrowserService.joinPath(parentCanonical, name);
            canonicalRef.set(targetPath);
            if (exists(transport, targetPath)) {
                throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS, "同名目录已存在: " + name);
            }
            try {
                transport.mkdir(targetPath);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "创建目录", transport.username(), targetPath);
            }
            return targetPath;
        }
    }

    /** 重命名审计记旧路径 canonical (操作对象是旧路径); 新落点可由前端回显 */
    public String rename(FileScope scope, RenameRequest req, CanonicalPathRef canonicalRef) {
        String newName = requireSafeName(req.newName(), "新名称");
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String canonical = pathGuard.guard(transport, scope, req.path());
            canonicalRef.set(canonical);
            String parent = parentOf(canonical);
            String targetPath = FileBrowserService.joinPath(parent, newName);
            if (targetPath.equals(canonical)) {
                // 同名重命名无意义但不报错, 直接返回
                return canonical;
            }
            if (exists(transport, targetPath)) {
                throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS, "同名文件已存在: " + newName);
            }
            try {
                transport.rename(canonical, targetPath);
            } catch (SftpException e) {
                // 服务器端兜底: 竞态下目标出现 / 权限不足等
                if (e.getStatus() == SftpConstants.SSH_FX_FAILURE && exists(transport, targetPath)) {
                    throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS, "同名文件已存在: " + newName);
                }
                throw FileErrorTranslator.translate(e, "改名", transport.username(), canonical);
            } catch (IOException e) {
                throw FileErrorTranslator.translate(e, "改名", transport.username(), canonical);
            }
            return targetPath;
        }
    }

    // ============== 复制 / 移动 ==============

    /**
     * 复制源 (文件或目录) 到目标目录 — 名称可改, 目录递归.
     * <p>
     * 用远端 {@code cp -a -f} 而不是"SFTP 逐条读再逐条写": 后者慢一个量级, 丢属主 / 权限 /
     * 时间戳 / 软链语义, 还得自己处理部分失败. {@code -a} 已含 {@code -p -d -R}
     * ({@code -d} = 不跟随软链), {@code -f} 让"用户明确勾了覆盖"时能替换只读目标.
     */
    public String copy(FileScope scope, CopyMoveRequest req, CanonicalPathRef canonicalRef) {
        return transfer(scope, req, canonicalRef, Action.COPY);
    }

    /**
     * 移动源到目标目录 — 同目录只改名请用 {@link #rename} (语义更明确, 也不会误报"移动到自身").
     * <p>
     * 统一用 {@code mv} 而不是 {@code sftp.rename}: 跨文件系统时 {@code rename(2)} 直接
     * {@code EXDEV} 失败, 而 {@code mv} 内部会自动退化为"复制 + 删除".
     */
    public String move(FileScope scope, CopyMoveRequest req, CanonicalPathRef canonicalRef) {
        return transfer(scope, req, canonicalRef, Action.MOVE);
    }

    /** 复制 / 移动的全部差异收在这里 —— 其余校验链条两者逐行共用, 避免规则各自漂移 */
    private enum Action {
        COPY("复制", "cp -a -f -- "),
        MOVE("移动", "mv -f -- ");

        final String label;
        final String command;

        Action(String label, String command) {
            this.label = label;
            this.command = command;
        }
    }

    /**
     * 复制 / 移动的共用实现 — 校验链条与 {@link #rename} 同构:
     * guard(源) → guard(目标目录) → 拼落点 → 自反/自嵌套 → 目标占用 → 条目阈值 → 执行.
     * <p>
     * 落点只能"拼"不能 guard: {@link PathGuard#guard} 基于 canonicalPath, 对<b>尚不存在</b>的
     * 路径会抛 FILE_NOT_FOUND (mkdir / rename 踩过同一个坑).
     * <p>
     * 审计 path 记<b>源</b> — 与 rename 同口径 ("操作对象"), 目标落点走日志;
     * canonicalRef 不再回填 target, 正是为了让 audited() 取到源路径.
     */
    private String transfer(FileScope scope, CopyMoveRequest req, CanonicalPathRef canonicalRef, Action action) {
        // 目标名称留空 = 沿用源名; 给了就必须是不含分隔符的纯名字 (与 mkdir / rename 同一条规则)
        String requestedName = req.newName() == null || req.newName().isBlank()
                ? null
                : requireSafeName(req.newName(), "目标名称");
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            // 1. 源存在性 — 交给 guard 判定, 顺带把"路径不存在"变成明确的 FILE_NOT_FOUND
            String source = pathGuard.guard(transport, scope, req.path());
            canonicalRef.set(source);
            SftpClient.Attributes sourceAttrs;
            try {
                sourceAttrs = transport.stat(source);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, action.label, transport.username(), source);
            }

            // 2. 目标目录必须已存在且是目录 — 不做"顺手创建" (打错一个字就多出一棵目录树)
            String dirCanonical = pathGuard.guard(transport, scope, req.targetDir());
            SftpClient.Attributes dirAttrs;
            try {
                dirAttrs = transport.stat(dirCanonical);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, action.label, transport.username(), dirCanonical);
            }
            if (!dirAttrs.isDirectory()) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID, "目标位置不是目录: " + dirCanonical);
            }

            String targetName = requestedName != null ? requestedName : basename(source);
            String target = FileBrowserService.joinPath(dirCanonical, targetName);

            // 3. 自反 / 自嵌套 —— 后者不拦的话 cp 会一路复制自己直到写满磁盘
            if (target.equals(source)) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID,
                        "源与目标位置相同 (" + target + "): "
                                + (requestedName == null ? "请换一个目标目录" : "请换一个目标名称"));
            }
            if (sourceAttrs.isDirectory() && target.startsWith(source + "/")) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID,
                        "不能把目录" + action.label + "到它自己的子目录里: " + target);
            }

            SftpClient.Attributes existing = lstatOrNull(transport, target);
            if (existing != null) {
                // 同名项是目录时无论 overwrite 如何都拒绝: cp / mv 遇到已存在目录会把源"塞进去",
                // 变成 target/source 而不是覆盖 —— 语义必然让人误解 (对齐上传 V13.3 的既定规则)
                if (existing.isDirectory()) {
                    throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS,
                            "目标位置已存在同名目录「" + targetName + "」: 请换一个目标名称或目录");
                }
                if (!req.overwrite()) {
                    throw new BusinessException(ResultCode.FILE_ALREADY_EXISTS,
                            "目标位置已存在同名文件「" + targetName + "」: 确认覆盖后重试, 或换个名称");
                }
            }

            // 4. 目录条目数阈值 — 超限直接拒绝, 别让用户对着转圈等到浏览器超时
            if (sourceAttrs.isDirectory()) {
                assertEntryCountWithinLimit(transport, source, action);
            }

            // 5. 执行 (数据全程留在远端, 不经过本服务)
            RemoteFileTransport.ExecResult r;
            try {
                r = transport.exec(
                        action.command + ShellQuote.quote(source) + " " + ShellQuote.quote(target),
                        properties.getFile().getCopyMoveTimeout());
            } catch (IOException e) {
                throw FileErrorTranslator.translate(e, action.label, transport.username(), source);
            }
            if (!r.exitOk()) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        action.label + "失败: " + failureReason(r));
            }
            log.info("[file] {}完成: {} → {}@{}", action.label, source, target,
                    transport.username(), scope.identity().ip());
            return target;
        }
    }

    /**
     * 源目录条目数阈值检查 — <b>带截断的计数</b>: {@code find} 数到上限 +1 行就停, 不做全量遍历.
     * <p>
     * {@code -P} 不跟随软链 (软链成环时 find 不会陷进去), {@code -xdev} 不跨文件系统.
     * 超过上限抛错并引导走终端 —— 这是"同步端点 + 无进度可报"这一组合下唯一诚实的处理.
     * <p>
     * 探测本身失败 (远端没有 find / 命令被禁) <b>不阻断操作</b>: 它只是"提前告知会很久"的优化,
     * 不是安全门槛 (与上传预检同一条理念), 兜底交给 copyMoveTimeout 与前端的 timeout: 0.
     */
    private void assertEntryCountWithinLimit(RemoteFileTransport transport, String dir, Action action) {
        int limit = properties.getFile().getCopyMoveMaxEntries();
        if (limit <= 0) {
            return;
        }
        long count;
        try {
            RemoteFileTransport.ExecResult r = transport.exec(
                    "find -P " + ShellQuote.quote(dir) + " -xdev 2>/dev/null | head -n " + (limit + 1) + " | wc -l",
                    probeTimeout());
            if (!r.exitOk()) {
                log.debug("[file] 目录条目数探测未成功 (按放行处理): {} — {}", dir, r.stderr());
                return;
            }
            count = Long.parseLong(r.stdout().trim());
        } catch (Exception e) {
            log.debug("[file] 目录条目数探测异常 (按放行处理): {} — {}", dir, e.toString());
            return;
        }
        if (count > limit) {
            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                    "这个目录（含子目录）超过 " + limit + " 个条目，" + action.label
                            + "会很慢而且没有进度可看。请在远程终端里用 cp / mv / tar 处理");
        }
    }

    /** 远端命令失败原因 — 优先 stderr 首行 (比"退出码 1"有用得多), 没有才退到 stdout / 退出码 */
    static String failureReason(RemoteFileTransport.ExecResult r) {
        if (r.timedOut()) {
            return "远端命令超时未返回";
        }
        String first = firstNonBlankLine(r.stderr());
        if (first != null) {
            return first;
        }
        first = firstNonBlankLine(r.stdout());
        return first != null ? first : "远端命令退出码 " + r.exitCode();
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

    /**
     * 权限变更 — 9 位权限组装为完整 st_mode 后 setStat, 不破坏文件类型位.
     */
    public String chmod(FileScope scope, ChmodRequest req, CanonicalPathRef canonicalRef) {
        int bits = PosixPermissions.parseOctal(req.permissions());
        if (bits < 0) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID,
                    "权限必须是 3 位 8 进制数 (如 644 / 755): " + req.permissions());
        }
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String canonical = pathGuard.guard(transport, scope, req.path());
            canonicalRef.set(canonical);
            try {
                SftpClient.Attributes attrs = transport.stat(canonical);
                int modeWithBits = PosixPermissions.withTypeBits(attrs.getPermissions(), bits);
                transport.setPermissions(canonical, modeWithBits);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "修改权限", transport.username(), canonical);
            }
            return canonical;
        }
    }

    // ============== 内部 ==============

    /**
     * 存在性探测收口 — 预检与上传兜底<b>共用</b>这一份实现.
     * <p>
     * 返回 Attributes (而非 boolean) 是为了让上传前预检顺带拿到 size / modifyTime / 是否目录,
     * 零额外 SSH 往返; 上传兜底只用它判 null.
     * <p>
     * 探测异常 (权限不足 / IO 故障) 一律保守视为"不存在": 让真正的写入操作失败并透出真实错误,
     * 而不是在这里编造一个"已存在"的假结论.
     * <b>这条口径预检与上传必须一致</b> —— 所以只保留这一个实现, 不要再另写一份 try-lstat.
     */
    private SftpClient.Attributes lstatOrNull(RemoteFileTransport transport, String path) {
        try {
            return transport.lstat(path);
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return null;
            }
            log.debug("[file] 存在性探测异常 (按不存在处理): {} — {}", path, e.toString());
            return null;
        } catch (IOException e) {
            log.debug("[file] 存在性探测 IO 异常 (按不存在处理): {}", path);
            return null;
        }
    }

    private boolean exists(RemoteFileTransport transport, String path) {
        return lstatOrNull(transport, path) != null;
    }

    /**
     * 文件名 sanitize — originalFilename 来自浏览器 (multipart 协议层),
     * targetDir 已过 PathGuard 但文件名仍可被构造绕过 (SPEC §4.3.2 关键约束 4).
     */
    static String sanitizeFilename(String original) {
        if (original == null || original.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "上传文件名为空");
        }
        // 浏览器可能带完整路径 (IE 老行为) — 取 basename
        String name = original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replace("\0", "").trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "上传文件名非法: " + original);
        }
        if (name.length() > 255) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "上传文件名过长 (上限 255)");
        }
        return name;
    }

    /** mkdir/rename 的名称要求: 不得含路径分隔符 (重命名/建目录不移动层级) */
    private String requireSafeName(String name, String label) {
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, label + "不能为空");
        }
        if (name.contains("/") || name.contains("\\") || name.contains("\0")
                || ".".equals(name) || "..".equals(name)) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID, label + "不得含路径分隔符: " + name);
        }
        if (name.length() > 255) {
            throw new BusinessException(ResultCode.BAD_REQUEST, label + "过长 (上限 255)");
        }
        return name;
    }

    /** parent 目录: canonical 路径的上一级 (根目录的 parent 仍是根) */
    static String parentOf(String canonical) {
        int idx = canonical.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return canonical.substring(0, idx);
    }

    /** 路径最后一段 (源名) — 复制 / 移动未指定目标名称时沿用它 */
    static String basename(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }

    /**
     * 编辑内容编码 — 按探测编码回写 (§3.3); 换行符还原为原始风格.
     */
    private byte[] encodeForWrite(String content, String encoding, String lineEnding) {
        String text = content;
        // 还原换行: 编辑器 (CodeMirror) 通常以 \n 保存 — 按原文件风格回写
        boolean crlf = "CRLF".equalsIgnoreCase(lineEnding);
        if (crlf) {
            // 先归一再展开, 防止编辑过程里混入的 \r\n 变 \r\r\n
            text = text.replace("\r\n", "\n").replace("\n", "\r\n");
        } else {
            text = text.replace("\r\n", "\n");
        }
        Charset charset = StandardCharsets.UTF_8;
        if (encoding != null && !encoding.isBlank()) {
            try {
                charset = Charset.forName(encoding);
            } catch (Exception e) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "不支持的文件编码: " + encoding + ", 已阻止保存");
            }
        }
        return text.getBytes(charset);
    }

    private String humanBytes(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0);
        }
        if (bytes >= 1024 * 1024) {
            return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
        }
        return String.format("%.1f KB", bytes / 1024.0);
    }

    private Duration probeTimeout() {
        return properties.getFile().getProbeTimeout();
    }
}
