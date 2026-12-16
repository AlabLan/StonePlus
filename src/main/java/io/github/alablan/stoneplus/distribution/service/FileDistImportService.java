package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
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
import io.github.alablan.stoneplus.distribution.support.FileDistTemplate;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 文件分发导入服务 (SPEC_FILE_DISTRIBUTION §2.1/§2.2) — Excel 解析 + 静态校验 + 行集落库.
 * <p>
 * 关键决策:
 * <ul>
 *     <li><strong>同步解析秒回</strong> — 纯 DB 操作, 不复制账号导入 @Async self-call 写法.</li>
 *     <li><strong>Excel 是输入不是真相源 (§0.3)</strong> — 解析后行集落库, 预检/执行/结果
 *     全部以库内行为准, 执行阶段不重读 Excel.</li>
 *     <li><strong>两个上传场景 (§2.2)</strong> — 不带 draftId 新建 DRAFT;
 *     带 draftId 覆盖已有 DRAFT (行集整体替换、taskId 不变、预检结果清空).
 *     已提交/终态拒绝覆盖. 修单唯一方式 = 重传覆盖, 与 Excel 解析 100% 同一条校验链路,
 *     不存在"网页编辑走一条校验、Excel 走另一条"的漂移 (行内编辑一期明确不做).</li>
 *     <li><strong>全部行 INVALID 保持 DRAFT</strong> — 可执行行数 = 0 阻断提交;
 *     不做 FAILED_DRAFT 特殊状态, 否则覆盖改错两次就掉进"草稿死了只能删了重建"的死胡同.</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileDistImportService {

    /** 系统虚拟目录黑名单 (PathGuard 同源) — 源/目标路径命中直接拒绝 */
    private static final Set<String> FORBIDDEN_ROOTS = Set.of("/proc", "/sys", "/dev", "/run");

    private final FileDistTaskMapper taskMapper;
    private final FileDistItemMapper itemMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final StonePlusProperties properties;

    // ============== 上传入口 (两个场景) ==============

    /** 场景一: 新建草稿. taskName 选填 (用户可读名称, NULL = 用 Excel 文件名兜底展示). */
    @Transactional
    public FileDistImportResult createDraft(MultipartFile file, String fileName, String taskName) {
        List<ParsedRow> rows = parse(file);
        return insertDraft(null, rows, fileName, taskName);
    }

    /** 场景二: 覆盖已有草稿 (行集整体替换, taskId 不变, 预检结果清空). taskName 非空时同步改名. */
    @Transactional
    public FileDistImportResult overrideDraft(String draftId, MultipartFile file, String fileName, String taskName) {
        FileDistTask task = taskMapper.selectById(draftId);
        if (task == null) {
            throw new BusinessException(ResultCode.FILE_DIST_TASK_NOT_FOUND);
        }
        if (task.getStatus() != FileDistTaskStatus.DRAFT) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE,
                    "该任务已提交执行, 不能覆盖; 如需重新分发请重新上传 Excel 新建任务");
        }
        List<ParsedRow> rows = parse(file);
        itemMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FileDistItem>()
                .eq(FileDistItem::getTaskId, draftId));
        return insertDraft(draftId, rows, fileName, taskName);
    }

    private FileDistImportResult insertDraft(String existingTaskId, List<ParsedRow> rows,
                                             String fileName, String taskName) {
        int max = properties.getFileDist().getMaxRows();
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.FILE_DIST_IMPORT_INVALID, "Excel 没有有效数据行");
        }
        if (rows.size() > max) {
            throw new BusinessException(ResultCode.FILE_DIST_IMPORT_INVALID,
                    "单次分发最多 " + max + " 行, 当前 " + rows.size() + " 行, 请拆分为多个任务");
        }

        List<FileDistItem> items = new ArrayList<>(rows.size());
        for (ParsedRow row : rows) {
            items.add(validateAndBuildItem(row, existingTaskId != null ? existingTaskId : nextTaskId()));
        }

        FileDistTask task;
        if (existingTaskId != null) {
            task = taskMapper.selectById(existingTaskId);
        } else {
            task = new FileDistTask();
            task.setId(nextTaskId());
            task.setStatus(FileDistTaskStatus.DRAFT);
            task.setOperator(OperatorUtils.currentUsername());
            task.setRowCount(0);
            task.setValidCount(0);
            task.setInvalidCount(0);
            task.setPreflightStatus(FileDistPreflightStatus.NONE);
            task.setSuccessCount(0);
            task.setFailedCount(0);
            task.setSkippedCount(0);
            task.setCancelledCount(0);
            task.setUploadFileName(fileName);
            task.setTaskName(taskName);
            taskMapper.insert(task);
        }

        int valid = 0, invalid = 0;
        for (FileDistItem item : items) {
            item.setTaskId(task.getId());
            itemMapper.insert(item);
            if (item.getStatus() == FileDistItemStatus.PENDING) {
                valid++;
            } else {
                invalid++;
            }
        }
        task.setRowCount(items.size());
        task.setValidCount(valid);
        task.setInvalidCount(invalid);
        if (existingTaskId != null) {
            // 覆盖重传: 行数刷新 + 预检结果清空 + 名称仅传了新值才更新 (CAS 仅 DRAFT, 与前置校验构成双保险)
            taskMapper.refreshAfterReimport(task.getId(), items.size(), valid, invalid, fileName, taskName);
        } else {
            taskMapper.updateById(task);
        }
        return new FileDistImportResult(task.getId(), items.size(), valid, invalid);
    }

    private static String nextTaskId() {
        return IdWorker.getIdStr();
    }

    // ============== 静态校验 (SPEC §2.2) ==============

    /**
     * 校验单行并构造 item — 任何校验失败都返回 status=INVALID 的 item (行级失败,
     * 不中断整批); 远端主机/账号按 ip+username 现查现挂 (缺失/禁用 → INVALID 点名).
     */
    private FileDistItem validateAndBuildItem(ParsedRow row, String taskId) {
        FileDistItem item = new FileDistItem();
        item.setId(IdWorker.getIdStr());
        item.setTaskId(taskId);
        item.setRowNum(row.rowNum());
        item.setSrcLocation(row.srcLocation());
        item.setSrcType(row.srcType());
        item.setSrcIp(row.srcIp());
        item.setSrcUsername(row.srcUsername());
        item.setSrcPath(row.srcPath());
        item.setDstIp(row.dstIp());
        item.setDstUsername(row.dstUsername());
        item.setDstPath(row.dstPath());
        item.setDstName(row.dstName());
        item.setMkdirFlag(row.mkdirFlag());
        item.setExistPolicy(row.existPolicy());
        item.setPreCommand(row.preCommand());
        item.setPostCommand(row.postCommand());
        item.setStatus(FileDistItemStatus.PENDING);

        // ---- 下拉值填了但解析失败 (优先于必填缺失报 — 值填了却说"缺失"会让用户困惑) ----
        if (row.invalidColumn() != null) {
            return invalidate(item, FileDistErrorCategory.INTERNAL, row.invalidColumn());
        }

        // ---- 必填缺失 (点名缺哪列; 源主机/账号仅远端源必填) ----
        List<String> missing = new ArrayList<>();
        if (row.srcLocation() == null) missing.add("源位置");
        if (row.srcType() == null) missing.add("源类型");
        if (isBlank(row.srcPath())) missing.add("源路径");
        if (row.srcLocation() == FileDistSrcLocation.REMOTE && isBlank(row.srcIp())) missing.add("源主机IP");
        if (row.srcLocation() == FileDistSrcLocation.REMOTE && isBlank(row.srcUsername())) missing.add("源账号");
        if (isBlank(row.dstIp())) missing.add("目标主机IP");
        if (isBlank(row.dstUsername())) missing.add("目标账号");
        if (isBlank(row.dstPath())) missing.add("目标父目录");
        if (row.mkdirFlag() == null) missing.add("目录不存在时创建");
        if (row.existPolicy() == null) missing.add("目标已存在时");
        if (!missing.isEmpty()) {
            return invalidate(item, FileDistErrorCategory.INTERNAL, "必填字段缺失: " + String.join("、", missing));
        }

        // ---- 跨列规则 ----
        if (row.srcLocation() == FileDistSrcLocation.LOCAL) {
            if (!isBlank(row.srcIp()) || !isBlank(row.srcUsername())) {
                return invalidate(item, FileDistErrorCategory.INTERNAL,
                        "源位置为「平台本机」时, 源主机IP 和 源账号 必须留空");
            }
        }
        // 目标名称两种模式通用 (落位名, 留空=源名称) — 2026-10-16 统一语义, 原先"仅目录模式可用"的限制取消
        if (row.srcType() == FileDistSrcType.DIR && row.existPolicy() == FileDistExistPolicy.OVERWRITE) {
            return invalidate(item, FileDistErrorCategory.INTERNAL,
                    "目录不支持直接覆盖, 请选择「备份后覆盖」(原目录会先备份再落新目录)");
        }
        if (!isBlank(row.dstName()) && row.dstName().contains("/")) {
            return invalidate(item, FileDistErrorCategory.INTERNAL, "目标名称只能是名称, 不能包含 /");
        }

        // ---- 路径形态 ----
        String pathError = checkPath("源路径", row.srcPath());
        if (pathError == null) {
            pathError = checkPath("目标父目录", row.dstPath());
        }
        if (pathError != null) {
            return invalidate(item, FileDistErrorCategory.INTERNAL, pathError);
        }
        // (尾斜杠已在 cleanPath 导入入口归一, 新旧写法等价; 旧"文件模式目标路径须含文件名"校验已随统一语义删除)

        // ---- 目标主机/账号解析 (远端源与目标侧都查; 缺失/禁用一律行失败) ----
        String dstError = resolveHostAccount(row.dstIp(), row.dstUsername(), item, false);
        if (dstError != null) {
            return invalidate(item, FileDistErrorCategory.INTERNAL, dstError);
        }
        if (row.srcLocation() == FileDistSrcLocation.REMOTE) {
            String srcError = resolveHostAccount(row.srcIp(), row.srcUsername(), item, true);
            if (srcError != null) {
                return invalidate(item, FileDistErrorCategory.INTERNAL, srcError);
            }
        }
        return item;
    }

    /** 主机/账号解析; 返回 null = 成功 (id 已写入 item), 否则返回用户可读错误 */
    private String resolveHostAccount(String ip, String username, FileDistItem item, boolean sourceSide) {
        Host host = hostMapper.selectByIp(ip);
        if (host == null) {
            return "主机 " + ip + " 不存在, 请先在主机管理创建该 IP";
        }
        if (host.getStatus() == HostStatus.DISABLED) {
            return "主机 " + ip + " 已禁用, 无法参与分发";
        }
        HostAccount account = accountMapper.selectByIpAndUsername(ip, username);
        if (account == null) {
            return "主机 " + ip + " 上不存在账号 " + username + ", 请先在 SSH账号管理创建";
        }
        if (!account.getHostId().equals(host.getId())) {
            return "账号 " + username + " 与主机 " + ip + " 不匹配, 请检查 IP 与用户名";
        }
        if (sourceSide) {
            item.setSrcHostId(host.getId());
            item.setSrcAccountId(account.getId());
        } else {
            item.setDstHostId(host.getId());
            item.setDstAccountId(account.getId());
        }
        return null;
    }

    /** 路径形态校验: 绝对路径 + 根路径拒绝 + 系统虚拟目录黑名单; 返回 null = 通过 */
    private String checkPath(String column, String path) {
        if (!path.startsWith("/")) {
            return column + "必须是绝对路径 (以 / 开头): " + path;
        }
        if (path.equals("/")) {
            return column + "不能是根目录 /, 请填写具体目录";
        }
        for (String forbidden : FORBIDDEN_ROOTS) {
            if (path.equals(forbidden) || path.startsWith(forbidden + "/")) {
                return column + " " + path + " 属于系统虚拟目录 (" + forbidden + "), 不允许分发";
            }
        }
        return null;
    }

    private static FileDistItem invalidate(FileDistItem item, FileDistErrorCategory category, String message) {
        item.setStatus(FileDistItemStatus.INVALID);
        item.setFailStage(FileDistStage.PARSE);
        item.setErrorCategory(category);
        item.setErrorMessage(message);
        return item;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    // ============== Excel 解析 (§2.1) ==============

    /**
     * 单行解析结果 (Excel 原始文本 → 结构化). 下拉列非法值保留原文,
     * {@code invalidColumn} 携带"列名 + 合法值"的完整提示 (null = 全部合法).
     */
    record ParsedRow(int rowNum, FileDistSrcLocation srcLocation, FileDistSrcType srcType,
                     String srcIp, String srcUsername, String srcPath,
                     String dstIp, String dstUsername, String dstPath, String dstName,
                     Boolean mkdirFlag, FileDistExistPolicy existPolicy,
                     String preCommand, String postCommand,
                     String invalidColumn) {
    }

    /**
     * EasyExcel Map 读取 — headRowNumber=1 默认, invoke 收到的已是数据行,
     * <b>不做 "if (num == 1) return" 盲跳</b> (会吞掉第一条数据, 服务导入实证的坑);
     * 示例行靠 "(示例)" 后缀内容识别 (FileDistTemplate.SAMPLE_SUFFIX 单一真相源).
     */
    private List<ParsedRow> parse(MultipartFile file) {
        InputStream inputStream;
        try {
            inputStream = file.getInputStream();
        } catch (java.io.IOException e) {
            throw new BusinessException(ResultCode.FILE_DIST_IMPORT_INVALID, "无法读取上传文件: " + e.getMessage());
        }

        java.util.concurrent.atomic.AtomicInteger rowNum = new java.util.concurrent.atomic.AtomicInteger(0);
        List<ParsedRow> result = new ArrayList<>();

        EasyExcel.read(inputStream, new ReadListener<Map<Integer, String>>() {
            @Override
            public void invoke(Map<Integer, String> data, AnalysisContext context) {
                int num = rowNum.incrementAndGet();
                // 行号列仅展示定位: 缺失/非数字自动顺延, 不因此判行无效
                int displayNum = parseRowNum(data.get(0), num);

                String srcLocationRaw = clean(data.get(1));
                String srcTypeRaw = clean(data.get(2));
                String srcIp = clean(data.get(3));
                String srcUsername = clean(data.get(4));
                String srcPath = cleanPath(data.get(5));
                String dstIp = clean(data.get(6));
                String dstUsername = clean(data.get(7));
                String dstPath = cleanPath(data.get(8));
                String dstName = cleanPath(data.get(9));
                String mkdirRaw = clean(data.get(10));
                String policyRaw = clean(data.get(11));
                // 命令列只剥首尾空白, 保留内部换行 (多行脚本语义)
                String preCommand = stripOnly(data.get(12));
                String postCommand = stripOnly(data.get(13));

                // 空行 (关键身份列全空) 跳过
                if (srcLocationRaw == null && srcTypeRaw == null && srcPath == null && dstIp == null) {
                    return;
                }
                // 模板示例行: 任一单元格带示例后缀则整行跳过
                if (endsWithSample(srcLocationRaw) || endsWithSample(srcTypeRaw) || endsWithSample(srcIp)
                        || endsWithSample(srcUsername) || endsWithSample(srcPath) || endsWithSample(dstIp)
                        || endsWithSample(dstUsername) || endsWithSample(dstPath)) {
                    return;
                }

                // 下拉列解析 (容错: 中文值精确匹配 + 英文枚举兜底)
                String invalidColumn = null;
                FileDistSrcLocation srcLocation = parseSrcLocation(srcLocationRaw);
                if (srcLocation == null && srcLocationRaw != null) {
                    invalidColumn = joinInvalid("源位置", srcLocationRaw, FileDistTemplate.SRC_LOCATION_OPTIONS);
                }
                FileDistSrcType srcType = parseSrcType(srcTypeRaw);
                if (srcType == null && srcTypeRaw != null) {
                    invalidColumn = joinInvalid("源类型", srcTypeRaw, FileDistTemplate.SRC_TYPE_OPTIONS);
                }
                Boolean mkdirFlag = parseYesNo(mkdirRaw);
                if (mkdirFlag == null && mkdirRaw != null) {
                    invalidColumn = joinInvalid("目录不存在时创建", mkdirRaw, FileDistTemplate.YES_NO_OPTIONS);
                }
                FileDistExistPolicy policy = parsePolicy(policyRaw);
                if (policy == null && policyRaw != null) {
                    invalidColumn = joinInvalid("目标已存在时", policyRaw, FileDistTemplate.EXIST_POLICY_OPTIONS);
                }

                result.add(new ParsedRow(displayNum, srcLocation, srcType, srcIp, srcUsername, srcPath,
                        dstIp, dstUsername, dstPath, dstName, mkdirFlag, policy,
                        preCommand, postCommand, invalidColumn));
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
                // no-op
            }
        }).sheet().doRead();

        return result;
    }

    private static int parseRowNum(String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String joinInvalid(String column, String raw, List<String> options) {
        return column + " 只支持 " + String.join(" / ", options) + ", 当前值: " + raw;
    }

    static FileDistSrcLocation parseSrcLocation(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (FileDistTemplate.SRC_LOCATION_REMOTE.equals(v) || "REMOTE".equalsIgnoreCase(v)) return FileDistSrcLocation.REMOTE;
        if (FileDistTemplate.SRC_LOCATION_LOCAL.equals(v) || "LOCAL".equalsIgnoreCase(v)) return FileDistSrcLocation.LOCAL;
        return null;
    }

    static FileDistSrcType parseSrcType(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (FileDistTemplate.SRC_TYPE_FILE.equals(v) || "FILE".equalsIgnoreCase(v)) return FileDistSrcType.FILE;
        if (FileDistTemplate.SRC_TYPE_DIR.equals(v) || "DIR".equalsIgnoreCase(v)) return FileDistSrcType.DIR;
        return null;
    }

    static Boolean parseYesNo(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (FileDistTemplate.YES_LABEL.equals(v) || "YES".equalsIgnoreCase(v) || "TRUE".equalsIgnoreCase(v)) return true;
        if (FileDistTemplate.NO_LABEL.equals(v) || "NO".equalsIgnoreCase(v) || "FALSE".equalsIgnoreCase(v)) return false;
        return null;
    }

    static FileDistExistPolicy parsePolicy(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (FileDistTemplate.POLICY_SKIP.equals(v) || "SKIP".equalsIgnoreCase(v)) return FileDistExistPolicy.SKIP;
        if (FileDistTemplate.POLICY_OVERWRITE.equals(v) || "OVERWRITE".equalsIgnoreCase(v)) return FileDistExistPolicy.OVERWRITE;
        if (FileDistTemplate.POLICY_BACKUP_OVERWRITE.equals(v) || "BACKUP_OVERWRITE".equalsIgnoreCase(v)) {
            return FileDistExistPolicy.BACKUP_OVERWRITE;
        }
        return null;
    }

    /** 单值列清洗: strip (覆盖全角空格/NBSP) + 空串归 null */
    private static String clean(String s) {
        if (s == null) return null;
        String stripped = s.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /**
     * 路径列清洗 (srcPath/dstPath/dstName): strip + 剥全部尾斜杠.
     * <p>
     * 尾斜杠对 {@code FileDistPaths.nameOf} 是毒 ("/a/aa/" → 末段空串): 远端目录模式
     * tar -C 参数为空串显式失败; 本机目录模式更毒 — tar 失败静默、空 tar 流 md5 自洽
     * 通过校验, 目标落地空目录"成功"。用户填不填尾斜杠都应 OK (Excel 手填自然习惯),
     * 故在导入入口静默归一, 而非报错教学。
     * <p>
     * 根 "/" 保留 (长度 1 不剥), 让 {@link #checkPath} 给出点名的根路径报错,
     * 而不是误报"必填缺失"; dstName 填 "/" 则落入既有"目标名称不能包含 /"校验。
     */
    private static String cleanPath(String s) {
        String v = clean(s);
        if (v == null) {
            return null;
        }
        while (v.length() > 1 && v.charAt(v.length() - 1) == '/') {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    /** 命令列清洗: 只剥 Unicode 首尾空白, 保留内部换行 (多行脚本走 heredoc 落地) */
    private static String stripOnly(String s) {
        if (s == null) return null;
        String stripped = s.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static boolean endsWithSample(String s) {
        return s != null && s.endsWith(FileDistTemplate.SAMPLE_SUFFIX);
    }

    /** 导入结果 (Service 内部传递; Controller 转换为 VO) */
    public record FileDistImportResult(String taskId, int rowCount, int validCount, int invalidCount) {
    }
}
