package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ImportCellUtils;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessImportRow;
import io.github.alablan.stoneplus.process.entity.ProcessImportRowStatus;
import io.github.alablan.stoneplus.process.entity.ProcessImportTask;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessImportRowMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessImportTaskMapper;
import io.github.alablan.stoneplus.process.service.IProcessImportService;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 服务纳管批量导入服务实现 (一期: 导入建草稿).
 * <p>
 * 设计决策 (2026-10-10, 与需求方对齐):
 * <ul>
 *     <li><strong>同步执行</strong> — 一期纯 DB 操作 (无 SSH), HTTP 请求内完成,
 *     返回时任务已到终态. 不复制账号导入的 {@code @Async} self-call 写法
 *     (self-call 绕过代理实际是同步, 见 V16 迁移注释; 二期引入 SSH 批量绑定时
 *     改走 task 系统, 而不是修这里).</li>
 *     <li><strong>复用 create 全部业务校验</strong> — 行处理只做"解析层"校验
 *     (必填缺失 / 枚举非法), 业务校验 (deployPath 黑名单 / 特征 shape /
 *     entryMode×execStart / 同主机唯一) 全部交给
 *     {@link IProcessManagedService#create}, {@code BusinessException} 消息
 *     直接落 errorMessage — 不重复实现, 避免两套规则漂移.</li>
 *     <li><strong>IP / 账号缺失一律行失败</strong> — 不自动建主机/账号
 *     (与账号导入 {@code upsertByIp} 先例刻意不同): IP 打错一个字会静默产生
 *     垃圾主机, 失败 + 原因说明能让用户立刻发现笔误.</li>
     *     <li><strong>同名 / 同路径服务 SKIPPED 不覆盖 (同主机同账号)</strong> —
     *     {@code PROCESS_MANAGED_NAME_DUPLICATE} (V26) 与
     *     {@code PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE} (V31) 降级为 SKIPPED
     *     (语义 = 已存在, 不覆盖参数值), 其他校验失败 = FAILED.</li>
 *     <li><strong>标签失败降级 warning</strong> — 标签是附加物, findOrCreate /
 *     绑定出意外不废掉已创建的服务, 行结果记 warningMessage.</li>
 *     <li><strong>行级独立事务</strong> — 不包大事务 (中途意外崩会整批回滚且
 *     任务卡 PROCESSING), 行结果逐行插入.</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessImportServiceImpl extends ServiceImpl<ProcessImportTaskMapper, ProcessImportTask>
        implements IProcessImportService {

    /** 单文件行数上限 (与账号导入一致) */
    private static final int MAX_ROWS = 10_000;

    private final ProcessImportRowMapper importRowMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final IProcessManagedService processManagedService;
    private final IProcessLabelService processLabelService;

    // ============== Controller 调用入口 ==============

    @Override
    public ProcessImportTask submit(MultipartFile file, String fileName) {
        // 1. 解析 Excel (同步, 限制行数)
        List<ImportRow> rows = parseExcel(file);
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.IMPORT_FILE_INVALID, "Excel 没有有效数据行");
        }
        if (rows.size() > MAX_ROWS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单文件最多 " + MAX_ROWS + " 行, 当前 " + rows.size() + " 行");
        }

        // 2. 创建任务 (PENDING), 行处理在本次请求内同步完成
        ProcessImportTask task = new ProcessImportTask();
        task.setId(IdWorker.getIdStr());
        task.setStatus(ImportTaskStatus.PENDING);
        task.setTotalRows(rows.size());
        task.setSuccessCount(0);
        task.setSkipCount(0);
        task.setFailCount(0);
        task.setAutoMatch(false);           // 二期「自动匹配+绑定」选项, 一期恒 false
        task.setFileName(fileName);
        // 导入是登录用户触发的 HTTP 请求 — 操作者 = 当前登录用户 (无上下文兜底 system)
        task.setOperator(OperatorUtils.currentUsername());
        save(task);

        // 3. 逐行处理 (同步; 二期改造点: autoMatch=true 时在此聚合 processIds 提交 task)
        processRows(task.getId(), rows);
        return getById(task.getId());
    }

    @Override
    public PageResult<ProcessImportTask> listAll(PageQuery query) {
        // 按创建时间倒序, 让最新的任务在最上面
        return PageResult.of(page(query.toMybatisPage(),
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProcessImportTask>()
                        .orderByDesc(ProcessImportTask::getCreateTime)));
    }

    @Override
    public List<ProcessImportRow> listRows(String taskId) {
        return importRowMapper.selectByTaskId(taskId);
    }

    // ============== 行处理 ==============

    private void processRows(String taskId, List<ImportRow> rows) {
        ProcessImportTask task = getById(taskId);
        task.setStatus(ImportTaskStatus.PROCESSING);
        updateById(task);

        int success = 0, skipped = 0, failed = 0;
        // 表内去重: (ip|username|serviceName) / (ip|username|deployPath) -> 首次出现的行号
        // (对齐落库唯一域 uk_host_account_name / uk_host_account_deploy_path, V26 / V31)
        Map<String, Integer> seen = new HashMap<>();
        Map<String, Integer> seenPath = new HashMap<>();

        for (ImportRow row : rows) {
            ProcessImportRow result;
            try {
                result = processRow(row, taskId, seen, seenPath);
            } catch (Exception e) {
                // 防御性兜底: processRow 内部已按 BusinessException 分类, 走到这里是未预期异常
                log.error("导入行处理异常: rowNum={}, ip={}, serviceName={}",
                        row.rowNum(), row.ip(), row.serviceName(), e);
                result = buildBaseRow(row, taskId);
                result.setStatus(ProcessImportRowStatus.FAILED);
                result.setErrorMessage("导入失败: " + e.getMessage());
            }
            importRowMapper.insert(result);
            switch (result.getStatus()) {
                case SUCCESS -> success++;
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        baseMapper.updateStage1Result(taskId, deriveImportStatus(success, skipped, failed),
                success, skipped, failed, Instant.now());
    }

    /**
     * 处理单行: 表内去重 → 解析层校验 → 解析 host/account → create 建草稿 → 绑标签.
     * <p>
     * 刻意不加 {@code @Transactional} — create 由 Service 自带事务, 标签步骤
     * 失败降级 warning 不回滚服务创建 (行级独立语义).
     */
    private ProcessImportRow processRow(ImportRow row, String taskId,
                                        Map<String, Integer> seen, Map<String, Integer> seenPath) {
        ProcessImportRow result = buildBaseRow(row, taskId);

        // ---- 表内去重 (同 IP + 同用户名 + 同服务名/同部署路径 — 与落库唯一域同口径, V26 / V31) ----
        String key = row.ip() + "|" + row.username() + "|" + row.serviceName();
        Integer firstRowNum = seen.putIfAbsent(key, row.rowNum());
        if (firstRowNum != null) {
            result.setStatus(ProcessImportRowStatus.SKIPPED);
            result.setErrorMessage("表内与第 " + firstRowNum + " 行重复 (相同 IP、用户名和服务名)");
            return result;
        }
        String pathKey = row.ip() + "|" + row.username() + "|" + row.deployPath();
        Integer firstPathRowNum = seenPath.putIfAbsent(pathKey, row.rowNum());
        if (firstPathRowNum != null) {
            result.setStatus(ProcessImportRowStatus.SKIPPED);
            result.setErrorMessage("表内与第 " + firstPathRowNum + " 行重复 (相同 IP、用户名和部署路径)");
            return result;
        }

        // ---- 解析层校验 (必填 / 枚举) — 具体指出缺哪列 ----
        List<String> missing = new ArrayList<>();
        if (row.ip() == null) missing.add("IP");
        if (row.username() == null) missing.add("SSH用户名");
        if (row.serviceName() == null) missing.add("服务名");
        if (row.deployPath() == null) missing.add("部署路径");
        if (row.entryMode() == null && row.entryModeRaw() == null) missing.add("入口模式");
        if (row.includePatterns().isEmpty()) missing.add("包含特征");
        if (!missing.isEmpty()) {
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("必填字段缺失: " + String.join("、", missing));
            return result;
        }
        // 入口模式填了但解析失败 — 单独给"合法值"提示 (比"必填缺失"更可行动)
        if (row.entryMode() == null) {
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("入口模式只支持「已运行」或「待启动」, 当前值: " + row.entryModeRaw());
            return result;
        }

        // ---- 解析 host / account (缺失一律失败, 不自动建 — 见类注释) ----
        Host host = hostMapper.selectByIp(row.ip());
        if (host == null) {
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("主机 " + row.ip() + " 不存在, 请先在主机管理创建该 IP");
            return result;
        }
        if (host.getStatus() == HostStatus.DISABLED) {
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("主机已禁用, 无法纳管服务");
            return result;
        }
        result.setHostId(host.getId());

        HostAccount account = accountMapper.selectByIpAndUsername(row.ip(), row.username());
        if (account == null) {
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("SSH 账号不存在, 请先在 SSH账号管理创建");            return result;
        }
        if (!account.getHostId().equals(host.getId())) {
            // 防御性: selectByIpAndUsername 按 uk_ip_user 命中, 理论上必然归属该 host
            result.setStatus(ProcessImportRowStatus.FAILED);
            result.setErrorMessage("SSH 账号与主机不匹配, 请检查 IP 与用户名");
            return result;
        }
        result.setAccountId(account.getId());

        // ---- 创建草稿 (复用 create 全部业务校验; 同名降级 SKIPPED, 其余失败) ----
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName(row.serviceName());
        entity.setEntryMode(row.entryMode());
        entity.setDeployPath(row.deployPath());
        entity.setExecStart(row.execStart());
        entity.setExecStop(row.execStop());
        entity.setMatchPatternsJson(JsonUtils.toJson(row.includePatterns()));
        entity.setExcludePatternsJson(row.excludePatterns().isEmpty()
                ? null : JsonUtils.toJson(row.excludePatterns()));
        entity.setCwdPattern(row.cwdPattern());
        String processId;
        try {
            processId = processManagedService.create(entity).getId();
        } catch (BusinessException e) {
            // "已存在不覆盖"语义降级 SKIPPED: name 重复 (V26) / deploy_path 重复 (V31) 同口径
            boolean duplicated = e.getResultCode() == ResultCode.PROCESS_MANAGED_NAME_DUPLICATE
                    || e.getResultCode() == ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE;
            result.setStatus(duplicated
                    ? ProcessImportRowStatus.SKIPPED
                    : ProcessImportRowStatus.FAILED);
            result.setErrorMessage(
                    e.getResultCode() == ResultCode.PROCESS_MANAGED_NAME_DUPLICATE
                            ? "该主机该账号下已存在同名服务, 已跳过 (不覆盖已有配置)"
                            : e.getResultCode() == ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE
                                    ? "该主机该账号下已存在同路径纳管, 已跳过 (不覆盖已有配置)"
                                    : e.getMessage());
            return result;
        }
        result.setProcessId(processId);
        result.setStatus(ProcessImportRowStatus.SUCCESS);

        // ---- 标签: findOrCreate + 绑定, 失败降级 warning 不废服务 ----
        if (!row.labels().isEmpty()) {
            try {
                List<String> labelIds = row.labels().stream()
                        .map(processLabelService::findOrCreateByName)
                        .map(ProcessLabel::getId)
                        .collect(Collectors.toList());
                processManagedService.updateLabels(processId, labelIds);
            } catch (Exception e) {
                log.warn("导入行标签绑定失败: rowNum={}, processId={}", row.rowNum(), processId, e);
                result.setWarningMessage("服务已创建, 但标签绑定失败: " + e.getMessage());
            }
        }
        return result;
    }

    private static ProcessImportRow buildBaseRow(ImportRow row, String taskId) {
        ProcessImportRow result = new ProcessImportRow();
        result.setId(IdWorker.getIdStr());
        result.setTaskId(taskId);
        result.setRowNum(row.rowNum());
        result.setIp(row.ip());
        result.setUsername(row.username());
        result.setServiceName(row.serviceName());
        result.setEntryMode(row.entryMode());
        result.setAutoMatch(false);          // 二期写入, 一期恒 0
        return result;
    }

    /** 终态判定 (纯函数, 可单测): skip 不算失败 — 全跳过也是 SUCCESS (没有任何行被创建失败) */
    static ImportTaskStatus deriveImportStatus(int success, int skipped, int failed) {
        if (failed == 0) return ImportTaskStatus.SUCCESS;
        if (success == 0 && skipped == 0) return ImportTaskStatus.FAILED;
        return ImportTaskStatus.PARTIAL;
    }

    // ============== Excel 解析 ==============

    /**
     * 单行解析结果 (Excel 原始文本 → 结构化).
     *
     * @param rowNum          Excel 行号 (表头 = 1)
     * @param ip              A 列
     * @param username        B 列
     * @param serviceName     C 列
     * @param deployPath      D 列
     * @param entryMode       E 列 (已解析; 非法值 = null → 行失败, 原文见 entryModeRaw)
     * @param entryModeRaw    E 列原始文本 (区分"没填"与"填了非法值", 提示文案用)
     * @param execStart       F 列 (保留换行 — 多行脚本走 heredoc 落地)
     * @param execStop        G 列
     * @param includePatterns H 列 (分号分隔, 已清洗)
     * @param excludePatterns I 列
     * @param cwdPattern      J 列 (单值)
     * @param labels          K 列 (分号分隔, 已清洗)
     */
    record ImportRow(int rowNum, String ip, String username, String serviceName, String deployPath,
                     ProcessEntryMode entryMode, String entryModeRaw, String execStart, String execStop,
                     List<String> includePatterns, List<String> excludePatterns,
                     String cwdPattern, List<String> labels) {}

    private List<ImportRow> parseExcel(MultipartFile file) {
        InputStream inputStream;
        try {
            inputStream = file.getInputStream();
        } catch (java.io.IOException e) {
            throw new BusinessException(ResultCode.IMPORT_FILE_INVALID, "无法读取上传文件: " + e.getMessage());
        }

        java.util.concurrent.atomic.AtomicInteger rowNum = new java.util.concurrent.atomic.AtomicInteger(0);
        List<ImportRow> result = new ArrayList<>();

        EasyExcel.read(inputStream, new ReadListener<Map<Integer, String>>() {
            @Override
            public void invoke(Map<Integer, String> data, AnalysisContext context) {
                // rowNum 从 1 起, 对应 Excel 数据区行号 (不含表头):
                // EasyExcel Map 读取默认 headRowNumber=1, 表头行不会进 invoke —
                // 所以这里不能再 "if (num == 1) return", 否则会把第一条数据行当表头跳掉.
                int num = rowNum.incrementAndGet();

                String ip = clean(data.get(0));
                String username = clean(data.get(1));
                String serviceName = clean(data.get(2));
                String deployPath = clean(data.get(3));
                String entryModeStr = clean(data.get(4));
                // 启动/停止命令只 strip 首尾, 保留内部换行与空白 (多行脚本语义)
                String execStart = stripOnly(data.get(5));
                String execStop = stripOnly(data.get(6));
                List<String> includePatterns = ImportCellUtils.splitMultiValue(data.get(7));
                List<String> excludePatterns = ImportCellUtils.splitMultiValue(data.get(8));
                String cwdPattern = clean(data.get(9));
                List<String> labels = ImportCellUtils.splitMultiValue(data.get(10));

                // 空行 (关键身份列全空) 跳过
                if (ip == null && username == null && serviceName == null) return;

                // 模板示例行: 任一单元格带示例后缀则整行跳过 (后缀单一真相源在 ProcessImportTemplate)
                if (endsWithSample(ip) || endsWithSample(username) || endsWithSample(serviceName)
                        || endsWithSample(deployPath) || endsWithSample(entryModeStr)) {
                    return;
                }

                result.add(new ImportRow(num, ip, username, serviceName, deployPath,
                        parseEntryMode(entryModeStr), entryModeStr, execStart, execStop,
                        includePatterns, excludePatterns, cwdPattern, labels));
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
                // no-op
            }
        }).sheet().doRead();

        return result;
    }

    /** 单值列清洗: strip (覆盖全角空格/NBSP) + 空串归 null */
    private static String clean(String s) {
        if (s == null) return null;
        String stripped = s.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** 命令列清洗: 只剥 Unicode 首尾空白, 保留内部换行 (多行脚本走 heredoc 落地) */
    private static String stripOnly(String s) {
        if (s == null) return null;
        String stripped = s.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static boolean endsWithSample(String s) {
        return s != null && s.endsWith(ProcessImportTemplate.SAMPLE_SUFFIX);
    }

    /**
     * 入口模式解析 (容错): 中文下拉值精确匹配 + RUNNING/PENDING 英文兜底 (大小写不敏感);
     * 非法值返回 null (行失败, 文案见 processRow).
     * 中文值引用 {@link ProcessImportTemplate} 的下拉常量 — 模板改文案此处自动跟随.
     */
    static ProcessEntryMode parseEntryMode(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (ProcessImportTemplate.ENTRY_MODE_RUNNING_LABEL.equals(v) || "RUNNING".equalsIgnoreCase(v)) {
            return ProcessEntryMode.RUNNING;
        }
        if (ProcessImportTemplate.ENTRY_MODE_PENDING_LABEL.equals(v) || "PENDING".equalsIgnoreCase(v)) {
            return ProcessEntryMode.PENDING;
        }
        return null;
    }
}
