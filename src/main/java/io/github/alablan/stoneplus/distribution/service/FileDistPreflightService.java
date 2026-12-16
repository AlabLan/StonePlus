package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.enums.FileDistErrorCategory;
import io.github.alablan.stoneplus.distribution.enums.FileDistExistPolicy;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import io.github.alablan.stoneplus.distribution.enums.FileDistStage;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文件分发预检服务 (SPEC_FILE_DISTRIBUTION §2.3).
 * <p>
 * 定位: 静态校验全绿 ≠ 能跑通 — 源路径写错 / 目标盘满 / 目标同名文件这些最常见的错
 * 静态校验根本查不到, 预检把"远端事实"在执行前查清并标到行上 (失败行 INVALID,
 * 与静态校验失败同池, 统一"跳过无效行"门槛).
 * <p>
 * 连接经济: 按 (主机, 账号) 去重后每身份<b>一条连接</b>探测其名下全部路径;
 * 平台本机源行零 SSH, 本地 stat 即时完成.
 * <p>
 * <b>线程模型: 整体同步 / 行级并发 / 连接内串行</b> — 行任务投 {@code sshExecutor}
 * (秒级 SSH 短任务本就是该池的设计画像; 管线积压时最坏排队 ~15s, 仍在 HTTP 30s 预算内),
 * 每身份一把锁保证单条 SFTP 连接上探测串行 (SftpClient 非线程安全), 不同主机互不等待;
 * 源段与目标段先后各持各的锁、绝不嵌套 — A→B 与 B→A 交叉分发无死锁.
 * <p>
 * 预检<b>无豁免分支</b> (§0.2): 两种模式的源侧全部可探测;
 * 唯一盲区是预检到执行之间的远端变化 (TOCTOU), 由执行期复核兜底.
 * <p>
 * 预检内部把路径拆为"父目录 + 名称"分别检测、分别报错 (§0.9), 模板不因此加列.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class FileDistPreflightService {

    /** 远端 du 扫描专用超时 — 大目录元数据扫描远超 probeTimeout 探测节奏 (见 remoteDuBytes) */
    private static final Duration DU_TIMEOUT = Duration.ofMinutes(2);

    private final FileDistTaskMapper taskMapper;
    private final FileDistItemMapper itemMapper;
    private final RemoteFileTransportFactory transportFactory;
    private final StonePlusProperties properties;
    /**
     * 复用 sshExecutor (行级并发探测) — @RequiredArgsConstructor 不复制字段上的
     * @Qualifier 到构造参数 (FileDistWorker 装配失败实证), 手写构造器把 @Qualifier
     * 放在参数上.
     */
    private final Executor sshExecutor;

    public FileDistPreflightService(FileDistTaskMapper taskMapper, FileDistItemMapper itemMapper,
                                    RemoteFileTransportFactory transportFactory, StonePlusProperties properties,
                                    @Qualifier("sshExecutor") Executor sshExecutor) {
        this.taskMapper = taskMapper;
        this.itemMapper = itemMapper;
        this.transportFactory = transportFactory;
        this.properties = properties;
        this.sshExecutor = sshExecutor;
    }

    /**
     * 对 DRAFT 的可执行行做远端事实探测 (同步, 秒级).
     * 返回 {passCount, failCount, noteCount}; note = 目标同名已存在 (黄色提示,
     * 配合行的"目标已存在时"策略, 不拦执行).
     */
    public FileDistPreflight preflight(String taskId) {
        FileDistTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.FILE_DIST_TASK_NOT_FOUND);
        }
        if (task.getStatus() != FileDistTaskStatus.DRAFT) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE, "仅草稿任务可以预检");
        }

        List<FileDistItem> rows = itemMapper.selectByTaskId(taskId);
        // 可预检行 = PENDING + 上次预检失败的行 (fail_stage=PRECHECK) — 预检可重复点,
        // 修好远端问题后重检能恢复行; 静态校验失败 (fail_stage=PARSE) 的行不参与
        List<FileDistItem> executable = rows.stream()
                .filter(r -> r.getStatus() == FileDistItemStatus.PENDING
                        || (r.getStatus() == FileDistItemStatus.INVALID && r.getFailStage() == FileDistStage.PRECHECK))
                .toList();
        for (FileDistItem row : executable) {
            if (row.getStatus() == FileDistItemStatus.INVALID) {
                // 重检复位: 上次的预检失败结论被本次探测覆盖
                row.setStatus(FileDistItemStatus.PENDING);
                row.setFailStage(null);
                row.setErrorCategory(null);
                row.setErrorMessage(null);
            }
        }

        // 身份 → 连接/锁: 每个 (主机, 账号) 一条连接 + 一把探测锁, 探测完统一关闭
        PreflightContext ctx = new PreflightContext();
        List<CompletableFuture<Void>> futures = executable.stream()
                .map(row -> CompletableFuture.runAsync(() -> probeRow(row, ctx), sshExecutor))
                .toList();
        // 全部行到终态才汇总 (任务行内已 catch 一切异常, future 不会 exceptional complete)
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        for (RemoteFileTransport t : ctx.transports.values()) {
            t.close();
        }
        int pass = ctx.pass.get();
        int fail = ctx.fail.get();
        int note = ctx.note.get();

        // 行数汇总刷新: 预检把 PENDING 行翻 INVALID (含重检复位后的再翻), 任务表快照必须跟随,
        // 否则列表/详情的"行数 (有效/无效)"永远停在上传时的静态值
        List<FileDistItem> afterRows = itemMapper.selectByTaskId(taskId);
        // 任务总字节护栏 (在行数汇总之前翻行, 快照才一致)
        fail += enforceTaskTotalBytesCap(afterRows);
        int validCount = (int) afterRows.stream().filter(r -> r.getStatus() == FileDistItemStatus.PENDING).count();
        int invalidCount = (int) afterRows.stream().filter(r -> r.getStatus() == FileDistItemStatus.INVALID).count();
        taskMapper.updateRowCounts(taskId, validCount, invalidCount);

        FileDistPreflightStatus status = fail == 0 ? FileDistPreflightStatus.PASSED : FileDistPreflightStatus.FAILED;
        if (taskMapper.updatePreflight(taskId, status, Instant.now()) == 0) {
            // 任务在预检过程中被提交/删除 — CAS 兜住, 结果不落库
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE,
                    "任务状态已变化, 预检结果未保存, 请刷新后重试");
        }
        return new FileDistPreflight(pass, fail, note);
    }

    public record FileDistPreflight(int passCount, int failCount, int noteCount) {
    }

    /**
     * 任务总字节护栏 (2026-10-21, 随单文件上限放宽到 20GiB 引入):
     * Σ 可执行行源大小 &gt; maxTaskTotalBytes 时全部可执行行翻 INVALID (与单行失败同池,
     * 无豁免分支) — 没有这条护栏, 100 行 × 20GB = 2TB 的一份 Excel 能把全局 20 条
     * 传输通道占死数天. 尺寸未知的行 (du 失败) 计不进总量, 护栏是尽力拦截不是精确计量.
     *
     * @return 本次翻入 INVALID 的行数 (调用方计入预检 fail 数)
     */
    private int enforceTaskTotalBytesCap(List<FileDistItem> afterRows) {
        long cap = properties.getFileDist().getMaxTaskTotalBytes();
        if (cap <= 0) {
            return 0;
        }
        long total = afterRows.stream()
                .filter(r -> r.getStatus() == FileDistItemStatus.PENDING)
                .map(FileDistItem::getSrcFileSize)
                .filter(s -> s != null && s > 0)
                .mapToLong(Long::longValue)
                .sum();
        if (total <= cap) {
            return 0;
        }
        String message = "本次任务预计传输总量约 " + humanSize(total) + ", 超过单任务上限 "
                + humanLimit(cap) + ", 请减少行数或拆分为多个任务后重新上传";
        int flipped = 0;
        for (FileDistItem row : afterRows) {
            if (row.getStatus() == FileDistItemStatus.PENDING) {
                row.setStatus(FileDistItemStatus.INVALID);
                row.setFailStage(FileDistStage.PRECHECK);
                row.setErrorCategory(FileDistErrorCategory.INTERNAL);
                row.setErrorMessage(message);
                itemMapper.updateById(row);
                flipped++;
            }
        }
        log.warn("[file-dist] 任务总字节超限: totalBytes={}, cap={}, flippedRows={}", total, cap, flipped);
        return flipped;
    }

    /**
     * 一次预检运行的共享上下文 — 每次调用新建, 无跨调用共享状态.
     * <p>
     * transports: 身份 → 连接 (懒建连, 必须在该身份的锁内调用); locks: 身份 → 探测锁,
     * 单条 SFTP 连接非线程安全, 同身份的行在锁上排队; 源段与目标段先后持锁、
     * 不嵌套, 无锁序死锁. pass/fail/note 并发计数.
     */
    private static final class PreflightContext {
        final Map<HostIdentity, RemoteFileTransport> transports = new ConcurrentHashMap<>();
        private final Map<HostIdentity, Object> locks = new ConcurrentHashMap<>();
        final AtomicInteger pass = new AtomicInteger();
        final AtomicInteger fail = new AtomicInteger();
        final AtomicInteger note = new AtomicInteger();

        Object lockFor(HostIdentity identity) {
            return locks.computeIfAbsent(identity, key -> new Object());
        }
    }

    /**
     * 单行探测 (跑在 sshExecutor 线程上) — 源段持源身份锁, 目标段持目标身份锁,
     * 两段先后执行不嵌套; 探测完行级落库 (行级独立写, 线程安全).
     * 行内 catch 一切异常 → future 永不 exceptional complete, 主线程 join 即汇总.
     */
    private void probeRow(FileDistItem row, PreflightContext ctx) {
        try {
            long srcSize;
            if (row.getSrcLocation() == FileDistSrcLocation.LOCAL) {
                srcSize = probeLocalSource(row); // 零 SSH, 无锁
            } else {
                HostIdentity srcIdentity = new HostIdentity(row.getSrcIp(), row.getSrcUsername());
                synchronized (ctx.lockFor(srcIdentity)) {
                    RemoteFileTransport t = transportFor(row, ctx, srcIdentity, true);
                    srcSize = probeRemoteSource(row, t);
                }
            }
            HostIdentity dstIdentity = new HostIdentity(row.getDstIp(), row.getDstUsername());
            String targetError;
            synchronized (ctx.lockFor(dstIdentity)) {
                RemoteFileTransport t = transportFor(row, ctx, dstIdentity, false);
                targetError = probeTarget(row, t, srcSize);
            }
            if (targetError != null) {
                // 目标侧探测返回文案 (而不是抛) 是历史签名; 统一转成 TARGET 侧失败
                throw new ProbeFail(FileDistErrorCategory.TARGET_DIR, targetError);
            }
            ctx.pass.incrementAndGet();
            if (Boolean.TRUE.equals(row.getDstExists())) {
                ctx.note.incrementAndGet();
            }
        } catch (ProbeFail e) {
            ctx.fail.incrementAndGet();
            row.setStatus(FileDistItemStatus.INVALID);
            row.setFailStage(FileDistStage.PRECHECK);
            row.setErrorCategory(e.category);
            row.setErrorMessage(e.getMessage());
        } catch (BusinessException e) {
            // transportFor 抛出的建连/认证 BusinessException 已带侧别文案
            ctx.fail.incrementAndGet();
            row.setStatus(FileDistItemStatus.INVALID);
            row.setFailStage(FileDistStage.PRECHECK);
            row.setErrorCategory(FileDistErrorCategory.INTERNAL);
            row.setErrorMessage(e.getMessage());
        } catch (Exception e) {
            ctx.fail.incrementAndGet();
            log.warn("[file-dist] 预检行探测异常: taskId={}, rowNum={}", row.getTaskId(), row.getRowNum(), e);
            row.setStatus(FileDistItemStatus.INVALID);
            row.setFailStage(FileDistStage.PRECHECK);
            row.setErrorCategory(FileDistErrorCategory.INTERNAL);
            row.setErrorMessage("预检失败: " + e.getMessage());
        }
        itemMapper.updateById(row);
    }

    /** 行级探测失败 — category 决定"该修哪头"的归类, message 是三要素用户文案 */
    private static final class ProbeFail extends RuntimeException {
        private final FileDistErrorCategory category;

        private ProbeFail(FileDistErrorCategory category, String message) {
            super(message);
            this.category = category;
        }
    }

    // ============== 单行探测 ==============

    /**
     * 源侧探测: 存在性 / 类型 / 大小 / 读权限 / (远端目录) 打包落盘空间.
     * 通过后把 src_file_size 写回行. 返回源侧大小 (目录 = du 估算).
     * 调用方必须持有该源身份的锁 (SFTP 连接串行).
     */
    private long probeRemoteSource(FileDistItem row, RemoteFileTransport t) {
        String ip = row.getSrcIp();
        String user = row.getSrcUsername();
        String path = row.getSrcPath();
        SftpClient.Attributes attrs = statOrNull(t, path);
        if (attrs == null) {
            throw new ProbeFail(FileDistErrorCategory.SOURCE_NOT_FOUND,
                    "源" + typeLabel(row) + " " + path + " 在 " + ip + " 上不存在 (账号 " + user + ")");
        }
        if (row.getSrcType() == FileDistSrcType.FILE) {
            if (!attrs.isRegularFile()) {
                throw new ProbeFail(FileDistErrorCategory.SOURCE_NOT_FILE,
                        "源路径 " + path + " 在 " + ip + " 上不是普通文件, 分发文件请填文件路径"
                                + " (要发目录请把源类型改为「目录」)");
            }
            long size = attrs.getSize();
            if (size > properties.getFileDist().getMaxFileBytes()) {
                throw new ProbeFail(FileDistErrorCategory.INTERNAL,
                        "源文件 " + path + " 大小 " + humanSize(size) + " 超过单文件上限 "
                                + humanLimit(properties.getFileDist().getMaxFileBytes()) + ", 请拆分后再分发");
            }
            try (InputStream in = t.read(path, 8192)) {
                in.read();
            } catch (Exception e) {
                throw new ProbeFail(FileDistErrorCategory.SOURCE_PERMISSION,
                        "源账号 " + user + "@" + ip + " 无权读取 " + path);
            }
            row.setSrcFileSize(size);
            return size;
        } else {
            if (!attrs.isDirectory()) {
                throw new ProbeFail(FileDistErrorCategory.SOURCE_NOT_FILE,
                        "源路径 " + path + " 在 " + ip + " 上不是目录, 分发目录请填目录路径"
                                + " (要发单个文件请把源类型改为「文件」)");
            }
            try {
                t.readDir(path);
            } catch (Exception e) {
                throw new ProbeFail(FileDistErrorCategory.SOURCE_PERMISSION,
                        "源账号 " + user + "@" + ip + " 无权读取目录 " + path);
            }
            long size = remoteDuBytes(t, path);
            if (size > 0 && size > properties.getFileDist().getMaxFileBytes()) {
                throw new ProbeFail(FileDistErrorCategory.INTERNAL,
                        "源目录 " + path + " 大小约 " + humanSize(size) + " 超过 "
                                + humanLimit(properties.getFileDist().getMaxFileBytes()) + " 上限, 请拆分后再分发");
            }
            // 打包文件落在源目录的父目录 — 该目录余量必须容得下打包产物 ×1.1
            // (打包不压缩, 产物体积 ≈ du 估算值)
            if (size > 0) {
                String parent = parentOf(path);
                long avail = remoteDfAvailBytes(t, parent);
                if (avail >= 0 && avail < size * 11 / 10) {
                    throw new ProbeFail(FileDistErrorCategory.SOURCE_DISK_FULL,
                            "源主机 " + ip + " 目录 " + parent + " 磁盘空间不足: 打包需要约 "
                                    + humanSize(size) + ", 当前剩余 " + humanSize(avail));
                }
            }
            row.setSrcFileSize(size > 0 ? size : null);
            return Math.max(size, 0);
        }
    }

    /** 平台本机源探测 — 零 SSH, 本地 stat / isReadable 即时完成 */
    private long probeLocalSource(FileDistItem row) {
        Path path = Path.of(row.getSrcPath());
        if (!Files.exists(path)) {
            throw new ProbeFail(FileDistErrorCategory.SOURCE_LOCAL_NOT_FOUND,
                    "平台本地源 " + row.getSrcPath() + " 不存在");
        }
        if (!Files.isReadable(path)) {
            throw new ProbeFail(FileDistErrorCategory.SOURCE_LOCAL_PERMISSION,
                    "平台进程用户无权读取本地源 " + row.getSrcPath());
        }
        try {
            if (row.getSrcType() == FileDistSrcType.FILE) {
                if (!Files.isRegularFile(path)) {
                    throw new ProbeFail(FileDistErrorCategory.SOURCE_NOT_FILE,
                            "本地源路径 " + row.getSrcPath() + " 不是普通文件, 分发文件请填文件路径");
                }
                long size = Files.size(path);
                if (size > properties.getFileDist().getMaxFileBytes()) {
                    throw new ProbeFail(FileDistErrorCategory.INTERNAL,
                            "本地源文件大小 " + humanSize(size) + " 超过单文件上限 "
                                    + humanLimit(properties.getFileDist().getMaxFileBytes()));
                }
                row.setSrcFileSize(size);
                return size;
            } else {
                if (!Files.isDirectory(path)) {
                    throw new ProbeFail(FileDistErrorCategory.SOURCE_NOT_FILE,
                            "本地源路径 " + row.getSrcPath() + " 不是目录");
                }
                // 本机目录 tar 流式直出零临时文件 — 无源侧磁盘余量检查;
                // 大小用本地 du -sk 估算 (3GB 护栏输入)
                long size = localDuBytes(path);
                if (size > 0 && size > properties.getFileDist().getMaxFileBytes()) {
                    throw new ProbeFail(FileDistErrorCategory.INTERNAL,
                            "本地源目录大小约 " + humanSize(size) + " 超过 "
                                    + humanLimit(properties.getFileDist().getMaxFileBytes()) + " 上限");
                }
                row.setSrcFileSize(size > 0 ? size : null);
                return Math.max(size, 0);
            }
        } catch (IOException e) {
            throw new ProbeFail(FileDistErrorCategory.SOURCE_LOCAL_READ,
                    "本地源 " + row.getSrcPath() + " 无法读取: " + e.getMessage());
        }
    }

    /**
     * 目标侧探测: 父目录存在/可写/磁盘余量 + 同名标注.
     * 文件模式 dst_path = 完整路径; 目录模式 dst_path = 目标父目录.
     * 返回 null = 通过, 否则错误文案.
     * 调用方必须持有该目标身份的锁 (SFTP 连接串行).
     */
    private String probeTarget(FileDistItem row, RemoteFileTransport t, long srcSize) {
        String ip = row.getDstIp();
        String user = row.getDstUsername();
        // 统一路径语义 (2026-10-16): 两种模式 dst_path 都 = 目标父目录, 直接探测它本身
        String parent = row.getDstPath();

        boolean parentExists = statOrNull(t, parent) != null;
        // 父目录存在性是三态展示的第二维度 (V25): false + 勾创建 = "父目录将创建",
        // false + 未勾 = 行无效 "父目录不存在"; 与 dstExists 独立落库
        row.setDstParentExists(parentExists);

        if (!parentExists) {
            // 父目录都不存在 → 落位目标必然不存在, 显式写 false (不写会让这批行在前端
            // 预检三态里永远停留在"未预检" — 2026-10-21 用户实测: 自动创建目录的行预检后仍显示未预检)
            row.setDstExists(false);
            if (!Boolean.TRUE.equals(row.getMkdirFlag())) {
                return "目标父目录 " + parent + " 在 " + ip + " 上不存在, 且该行未勾选「目录不存在时创建」";
            }
            // 就近找存在的祖先探测可写 + 余量 (mkdir -p 的真实落点)
            String existingAncestor = nearestExistingAncestor(t, parent);
            if (!"ok".equals(probeWritable(t, existingAncestor))) {
                return "目标账号 " + user + "@" + ip + " 无权在 " + existingAncestor + " 下创建目录";
            }
            return checkSpace(remoteDfAvailBytes(t, existingAncestor), row, srcSize, ip);
        }

        String writable = probeWritable(t, parent);
        if (!"ok".equals(writable)) {
            return "目标账号 " + user + "@" + ip + " " + writable;
        }
        String spaceError = checkSpace(remoteDfAvailBytes(t, parent), row, srcSize, ip);
        if (spaceError != null) {
            return spaceError;
        }

        // 同名标注 (不拦执行, 配合"目标已存在时"策略: 覆盖→黄 / 备份后覆盖→黄 / 跳过→灰)
        // 统一语义: 两种模式都探测 {dst_path}/{目标名称||源名称}; 类型冲突 (文件位上有目录 / 目录位上有文件) 拦截
        try {
            String targetName = row.getDstName() != null ? row.getDstName() : nameOf(row.getSrcPath());
            SftpClient.Attributes attrs = statOrNull(t, joinPath(parent, targetName));
            if (attrs != null) {
                boolean modeConflict = row.getSrcType() == FileDistSrcType.FILE
                        ? attrs.isDirectory()
                        : !attrs.isDirectory();
                if (modeConflict) {
                    return row.getSrcType() == FileDistSrcType.FILE
                            ? "目标位置 " + parent + "/" + targetName + " 已存在同名目录, 无法把文件写到这个位置"
                            : "目标位置 " + parent + "/" + targetName + " 已存在同名文件, 无法把目录落位到这里";
                }
                row.setDstExists(true);
            } else {
                // 确认不存在 → 显式写 false (dstExists 三态: true=同名已存在 / false=无同名 /
                // null=未预检或探测异常 — 前端预检 chips 与预期结果列都按三态推演, 只写 true
                // 会让"无同名"行永远停留在"未预检")
                row.setDstExists(false);
            }
        } catch (Exception e) {
            // 同名探测失败只影响黄色标注, 不拦执行; 判定不了就归 null (前端显示"未预检")
            row.setDstExists(null);
            log.debug("[file-dist] 同名探测失败: rowNum={}", row.getRowNum(), e);
        }
        return null;
    }

    /**
     * 磁盘余量判断: 需求 = 源大小 ×1.1.
     * 文件"备份后覆盖"再叠加旧文件体积 (cp -p 同盘副本); 目录备份是 mv 改名零拷贝, 不占额外空间.
     * df 不可用 (&lt;0) 不阻塞 — 执行期兜底.
     */
    private String checkSpace(long avail, FileDistItem row, long srcSize, String ip) {
        if (avail < 0) {
            return null;
        }
        long required = srcSize * 11 / 10;
        if (row.getSrcType() == FileDistSrcType.FILE
                && Boolean.TRUE.equals(row.getDstExists())
                && row.getExistPolicy() == FileDistExistPolicy.BACKUP_OVERWRITE) {
            required += srcSize;
        }
        if (avail < required) {
            return "目标主机 " + ip + " 磁盘空间不足: 需要约 " + humanSize(Math.max(required, 0))
                    + ", 当前剩余 " + humanSize(avail);
        }
        return null;
    }

    // ============== 连接与远端命令辅助 ==============

    /**
     * 取 (或建) 行对应身份的连接 — <b>必须在该身份的锁内调用</b> (懒建连防并发重复建连,
     * 且建连后立即被同锁内的探测使用). 建连失败按源/目标侧给出分类文案.
     */
    private RemoteFileTransport transportFor(FileDistItem row, PreflightContext ctx,
                                             HostIdentity identity, boolean sourceSide) {
        RemoteFileTransport existing = ctx.transports.get(identity);
        if (existing != null) {
            return existing;
        }
        String ip = identity.ip();
        String user = identity.user();
        try {
            RemoteFileTransport created = transportFactory.open(identity);
            ctx.transports.put(identity, created);
            return created;
        } catch (BusinessException e) {
            String side = sourceSide ? "源" : "目标";
            FileDistErrorCategory category = sourceSide
                    ? (e.getResultCode() == ResultCode.HOST_AUTH_FAILED
                        ? FileDistErrorCategory.SOURCE_AUTH : FileDistErrorCategory.SOURCE_CONNECT)
                    : (e.getResultCode() == ResultCode.HOST_AUTH_FAILED
                        ? FileDistErrorCategory.TARGET_AUTH : FileDistErrorCategory.TARGET_CONNECT);
            if (e.getResultCode() == ResultCode.HOST_AUTH_FAILED) {
                throw new ProbeFail(category, side + "账号 " + user + "@" + ip + " 认证失败, 请检查账号密码");
            }
            throw new ProbeFail(category, side + "主机 " + ip + " 连接失败, 请确认主机可达");
        }
    }

    /**
     * 探测性写入判可写 — 建临时探针文件再删除.
     * 权限位判定在 ACL / 只读挂载下会说谎, 实际写一次才是远端事实.
     * 返回 "ok" 或错误说明 (不含账号前缀, 调用方拼接).
     */
    private String probeWritable(RemoteFileTransport t, String dir) {
        String probe = joinPath(dir, ".stoneplus-dist-probe." + System.nanoTime());
        try (OutputStream out = t.write(probe, 4096,
                List.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
            out.write(1);
        } catch (Exception e) {
            return "无权写入目录 " + dir;
        }
        try {
            t.remove(probe);
        } catch (Exception ignored) {
            // 探针清理失败不影响判定
        }
        return "ok";
    }

    /** stat 包装: 不存在返回 null, 其他异常原样抛 (调用方按"无法访问"处理) */
    private SftpClient.Attributes statOrNull(RemoteFileTransport t, String path) {
        try {
            return t.stat(path);
        } catch (org.apache.sshd.sftp.common.SftpException e) {
            if (e.getStatus() == org.apache.sshd.sftp.common.SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return null;
            }
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /** 向上找最近的存在祖先 (mkdir -p 的落点校验); 到根都没有返回 "/" */
    private String nearestExistingAncestor(RemoteFileTransport t, String path) {
        String cur = parentOf(path);
        while (true) {
            if (statOrNull(t, cur) != null) {
                return cur;
            }
            if ("/".equals(cur)) {
                return cur;
            }
            cur = parentOf(cur);
        }
    }

    /** 远端 du -sk → 字节 (POSIX 兼容, 不用 GNU -b); 失败返回 -1 */
    private long remoteDuBytes(RemoteFileTransport t, String path) {
        try {
            // 独立超时而非 probeTimeout: du 是全目录元数据扫描, 大目录 (20GB 级/万级文件)
            // 远超 10s 探测节奏, 静默失败会让尺寸护栏与目标盘余量检查全部失效
            RemoteFileTransport.ExecResult r = t.exec("du -sk -- " + ShellQuote.quote(path), DU_TIMEOUT);
            if (!r.exitOk()) {
                return -1;
            }
            return Long.parseLong(r.stdout().trim().split("\\s+")[0]) * 1024L;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 远端 df -kP → 可用字节 (POSIX 输出第 4 列); 失败返回 -1 */
    private long remoteDfAvailBytes(RemoteFileTransport t, String path) {
        try {
            RemoteFileTransport.ExecResult r = t.exec("df -kP -- " + ShellQuote.quote(path),
                    properties.getFile().getProbeTimeout());
            if (!r.exitOk()) {
                return -1;
            }
            String[] lines = r.stdout().trim().split("\n");
            String[] fields = lines[lines.length - 1].trim().split("\\s+");
            if (fields.length < 4) {
                return -1;
            }
            return Long.parseLong(fields[3]) * 1024L;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 本地 du -sk → 字节; 失败退 Files.walk 汇总, 再失败返回 -1 */
    private long localDuBytes(Path path) {
        try {
            Process p = new ProcessBuilder("du", "-sk", path.toString()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes());
            p.waitFor();
            return Long.parseLong(out.trim().split("\\s+")[0]) * 1024L;
        } catch (Exception e) {
            try {
                return Files.walk(path).mapToLong(f -> {
                    try {
                        return Files.isRegularFile(f) ? Files.size(f) : 0;
                    } catch (IOException ex) {
                        return 0;
                    }
                }).sum();
            } catch (IOException e2) {
                return -1;
            }
        }
    }

    // ============== 路径小工具 (行执行器同语义, 保持双侧一致) ==============

    /** 父目录: /a/b/c → /a/b, /a → / (入参为规范化无尾斜杠路径) */
    static String parentOf(String path) {
        int idx = path.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return path.substring(0, idx);
    }

    /** 末段名称: /a/b/c → c, /a → a */
    static String nameOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }

    static String joinPath(String parent, String name) {
        return parent.endsWith("/") ? parent + name : parent + "/" + name;
    }

    private static String typeLabel(FileDistItem row) {
        return row.getSrcType() == FileDistSrcType.DIR ? "目录" : "文件";
    }

    private static String humanSize(long bytes) {
        if (bytes < 0) {
            return "未知";
        }
        if (bytes < 1024L * 1024) {
            return String.format("%.0fKB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format("%.1fMB", bytes / 1024.0 / 1024.0);
        }
        return String.format("%.2fGB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    /** 上限类文案: GiB 整数倍显示整数 (20GB / 1TB), 非整数倍退 humanSize */
    private static String humanLimit(long bytes) {
        long gib = 1024L * 1024 * 1024;
        if (bytes > 0 && bytes % gib == 0) {
            long gb = bytes / gib;
            return gb % 1024 == 0 ? (gb / 1024) + "TB" : gb + "GB";
        }
        return humanSize(bytes);
    }
}
