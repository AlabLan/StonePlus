package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ImportCellUtils;
import io.github.alablan.stoneplus.host.entity.AccountImportRow;
import io.github.alablan.stoneplus.host.entity.AccountImportTask;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.ImportRowStatus;
import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import io.github.alablan.stoneplus.host.mapper.AccountImportRowMapper;
import io.github.alablan.stoneplus.host.mapper.AccountImportTaskMapper;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.IAccountImportService;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.host.service.OpOrchestrationHelper;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 账号批量导入服务实现.
 * <p>
 * 先解析并保存导入行, 再通过业务编排将账号检查和主机采集提交到通用任务系统.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountImportServiceImpl extends ServiceImpl<AccountImportTaskMapper, AccountImportTask>
        implements IAccountImportService {

    /** 单文件行数上限 */
    private static final int MAX_ROWS = 10_000;

    private final AccountImportRowMapper importRowMapper;
    private final HostAccountMapper accountMapper;
    private final HostCredentialService credentialService;
    private final IHostService hostService;
    private final IAccountLabelService accountLabelService;
    private final AccountLabelRelationMapper labelRelationMapper;
    private final OpOrchestrationHelper opOrchestration;

    // ============== Controller 调用入口 ==============

    @Override
    public AccountImportTask submit(MultipartFile file, String fileName) {
        // 1. 解析 Excel (同步, 限制行数)
        List<ImportRow> rows = parseExcel(file);
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "Excel 没有有效数据行");
        }
        if (rows.size() > MAX_ROWS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单文件最多 " + MAX_ROWS + " 行, 当前 " + rows.size() + " 行");
        }

        // 2. 创建任务 (PENDING), 由 importExecutor 异步消费
        AccountImportTask task = new AccountImportTask();
        task.setId(IdWorker.getIdStr());
        task.setStatus(ImportTaskStatus.PENDING);
        task.setTotalRows(rows.size());
        task.setSuccessCount(0);
        task.setOverwriteCount(0);
        task.setFailCount(0);
        task.setFileName(fileName);
        // 导入是登录用户触发的 HTTP 请求 — 操作者 = 当前登录用户 (无上下文兜底 system)
        task.setOperator(OperatorUtils.currentUsername());
        save(task);

        // 3. 触发 stage 1 异步执行
        processStage1(task.getId(), rows);
        return task;
    }

    @Override
    public PageResult<AccountImportTask> listAll(PageQuery query) {
        // 按创建时间倒序, 让最新的任务在最上面
        return PageResult.of(page(query.toMybatisPage(),
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AccountImportTask>()
                        .orderByDesc(AccountImportTask::getCreateTime)));
    }

    @Override
    public List<AccountImportRow> listRows(String taskId) {
        return importRowMapper.selectByTaskId(taskId);
    }

    // ============== 阶段 1: 解析 + 入库 + fan-out ==============

    @Async("importExecutor")
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void processStage1(String taskId, List<ImportRow> rows) {
        AccountImportTask task = getById(taskId);
        task.setStatus(ImportTaskStatus.PROCESSING);
        updateById(task);

        int success = 0, overwritten = 0, failed = 0;
        Map<String, String> ipToHostId = new HashMap<>();
        List<String> newHostIds = new ArrayList<>();
        List<String> newOrOverwrittenAccountIds = new ArrayList<>();

        for (ImportRow row : rows) {
            try {
                RowOutcome outcome = processOneRow(row, taskId, ipToHostId);
                importRowMapper.insert(outcome.importRow());
                switch (outcome.importRow().getStatus()) {
                    case SUCCESS -> { success++; newOrOverwrittenAccountIds.add(outcome.importRow().getAccountId()); }
                    case OVERWRITTEN -> { overwritten++; newOrOverwrittenAccountIds.add(outcome.importRow().getAccountId()); }
                    default -> failed++;
                }
                if (outcome.hostCreated()) newHostIds.add(outcome.hostId());
            } catch (Exception e) {
                log.error("导入行 {} 失败: ip={}, user={}", row.rowNum(), row.ip(), row.username(), e);
                importRowMapper.insert(buildFailedRow(row, taskId, e.getMessage()));
                failed++;
            }
        }

        baseMapper.updateStage1Result(taskId, deriveImportStatus(success, overwritten, failed),
                success, overwritten, failed, Instant.now());

        // fan-out 到 task 系统 (防御性去重)
        opOrchestration.afterImport(
                newHostIds.stream().distinct().collect(Collectors.toList()),
                newOrOverwrittenAccountIds.stream().distinct().toList());
    }

    // ============== processStage1 子方法 ==============

    /** 单行处理结果 (内部载体) */
    private record RowOutcome(AccountImportRow importRow, String hostId, boolean hostCreated) {}

    /**
     * 处理单行导入: 校验 → 解析标签 → upsert host → 创建/覆盖账号 (+标签关联) → 构造 importRow.
     * <p>
     * 标签解析 ({@link #resolveLabelIds}) 刻意前置到所有写库动作之前:
     * findOrCreate 是标签链路唯一的现实失败源, 它失败时行记 FAILED 且<b>零落库</b>,
     * 维持 "FAILED 行不落库" 的不变量 (与服务导入 "FAILED 行无 processId" 同一语义).
     * 若把标签放在账号 insert 之后, 失败会造成 "行 FAILED 但账号已存在" 的脏行,
     * 且该行不进 fan-out 会静默跳过导入后的 SSH 校验.
     */
    private RowOutcome processOneRow(ImportRow row, String taskId, Map<String, String> ipToHostId) {
        AccountImportRow importRow = buildBaseImportRow(row, taskId);

        if (row.ip() == null || row.username() == null
                || row.password() == null || row.accountType() == null) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "必填字段缺失");
        }

        // 标签名 → labelId (findOrCreate), 失败直接上抛 → 行 FAILED, 此刻尚未写任何表
        List<String> labelIds = resolveLabelIds(row.labels());

        // upsert host (ip 维度缓存, 避免重复查 DB)
        final boolean[] createdFlag = {false};
        String hostId = ipToHostId.computeIfAbsent(row.ip(), ip -> {
            IHostService.UpsertResult r = hostService.upsertByIp(ip, CreatedSource.IMPORT);
            if (r.created()) {
                createdFlag[0] = true;
                importRow.setHostCreated(true);
            }
            return r.host().getId();
        });

        // 创建或覆盖账号
        HostAccount existing = accountMapper.selectByIpAndUsername(row.ip(), row.username());
        String encryptedPwd = credentialService.encrypt(row.password());

        if (existing != null) {
            if (row.overwrite()) {
                existing.setPassword(encryptedPwd);
                existing.setAccountType(row.accountType());
                existing.setPasswordExpirePending(true);
                accountMapper.updateById(existing);
                importRow.setStatus(ImportRowStatus.OVERWRITTEN);
                importRow.setAccountId(existing.getId());
                // 覆盖行: 标签列填了才全量替换; 留空 = 不动 (不能照搬 update API
                // "空数组=清空" 的语义, 否则没填标签的行会静默清掉已有标签)
                replaceLabels(existing.getId(), labelIds);
            } else {
                importRow.setStatus(ImportRowStatus.SKIPPED);
                importRow.setErrorMessage("账号已存在且未勾选覆盖");
            }
        } else {
            HostAccount account = new HostAccount();
            account.setId(IdWorker.getIdStr());
            account.setHostId(hostId);
            account.setIp(row.ip());
            account.setUsername(row.username());
            account.setPassword(encryptedPwd);
            account.setAccountType(row.accountType());
            account.setPasswordExpirePending(true);
            accountMapper.insert(account);
            importRow.setStatus(ImportRowStatus.SUCCESS);
            importRow.setAccountId(account.getId());
            replaceLabels(account.getId(), labelIds);
        }

        return new RowOutcome(importRow, hostId, createdFlag[0]);
    }

    /** 构造导入行基础字段 (try/catch 共用, 消除重复) */
    private static AccountImportRow buildBaseImportRow(ImportRow row, String taskId) {
        AccountImportRow importRow = new AccountImportRow();
        importRow.setId(IdWorker.getIdStr());
        importRow.setTaskId(taskId);
        importRow.setRowNum(row.rowNum());
        importRow.setIp(row.ip());
        importRow.setUsername(row.username());
        importRow.setAccountType(row.accountType());
        importRow.setOverwrite(row.overwrite());
        return importRow;
    }

    /** 构造失败行记录 */
    private static AccountImportRow buildFailedRow(ImportRow row, String taskId, String errorMsg) {
        AccountImportRow errRow = buildBaseImportRow(row, taskId);
        errRow.setStatus(ImportRowStatus.FAILED);
        errRow.setErrorMessage(errorMsg);
        return errRow;
    }

    /**
     * 标签名列表 → labelId 列表 (findOrCreate, 名称统一 strip + 小写).
     * 空/无标签返回空列表; 失败 (空名/DB 异常) 直接上抛,
     * 由 {@code processStage1} 的行级 catch 记 FAILED.
     */
    private List<String> resolveLabelIds(List<String> labelNames) {
        if (labelNames == null || labelNames.isEmpty()) {
            return List.of();
        }
        return labelNames.stream()
                .map(accountLabelService::findOrCreateByName)
                .map(AccountLabel::getId)
                .toList();
    }

    /**
     * 绑定标签 (全量替换语义): 先清旧关联再插入, 重复标签名由 distinct 去重.
     * labelIds 为空时不动 — 模板标签列留空表达 "不参与", 不得清空已有标签.
     * <p>
     * 写法镜像 {@code HostAccountServiceImpl#assignLabels} (id 由 MyBatis-Plus
     * ASSIGN_ID 在参数处理期生成, createTime 显式 set — 自定义批量 SQL 不走自动填充).
     */
    private void replaceLabels(String accountId, List<String> labelIds) {
        if (labelIds.isEmpty()) {
            return;
        }
        labelRelationMapper.deleteByAccountId(accountId);
        Instant now = Instant.now();
        List<AccountLabelRelation> relations = labelIds.stream().distinct()
                .map(lid -> {
                    AccountLabelRelation r = new AccountLabelRelation();
                    r.setAccountId(accountId);
                    r.setLabelId(lid);
                    r.setCreateTime(now);
                    return r;
                })
                .toList();
        labelRelationMapper.batchInsert(relations);
    }

    /** 终态判定 (纯函数, 可单测) */
    static ImportTaskStatus deriveImportStatus(int success, int overwritten, int failed) {
        if (failed == 0) return ImportTaskStatus.SUCCESS;
        if (success == 0 && overwritten == 0) return ImportTaskStatus.FAILED;
        return ImportTaskStatus.PARTIAL;
    }

    // ============== Excel 解析 ==============

    private List<ImportRow> parseExcel(MultipartFile file) {
        AtomicInteger rowNum = new AtomicInteger(0);
        List<ImportRow> result = new ArrayList<>();

        java.io.InputStream inputStream;
        try {
            inputStream = file.getInputStream();
        } catch (java.io.IOException e) {
            throw new BusinessException(ResultCode.IMPORT_FILE_INVALID, "无法读取上传文件: " + e.getMessage());
        }

        EasyExcel.read(inputStream, new ReadListener<Map<Integer, String>>() {
            @Override
            public void invoke(Map<Integer, String> data, AnalysisContext context) {
                // rowNum 从 1 起, 对应 Excel 数据区行号 (不含表头).
                // EasyExcel Map 读取默认 headRowNumber=1, 表头行不会进 invoke —
                // 不能再写 "if (num == 1) return": 那会把第一条数据行当表头跳掉
                // (模板下恰好跳掉的是示例行属歪打正着, 用户删掉示例行后首行数据会被静默吞掉;
                // 2026-10-13 删除该分支, 与服务导入解析器同一机制, 示例行靠 "(示例)" 后缀判定).
                int num = rowNum.incrementAndGet();

                String ip = trimToNull(data.get(0));
                String username = trimToNull(data.get(1));
                String password = trimToNull(data.get(2));
                String accountTypeStr = trimToNull(data.get(3));
                String overwriteStr = trimToNull(data.get(4));
                // F 列: 账号标签 (可选, 分号分隔; strip 覆盖全角空格/NBSP, 与服务导入同一工具)
                List<String> labels = ImportCellUtils.splitMultiValue(data.get(5));

                // 空行 (全部为空) 跳过
                if (ip == null && username == null && password == null) return;

                // 模板示例行: 任一单元格带 "(示例)" 后缀则整行跳过
                if ((ip != null && ip.endsWith("(示例)"))
                        || (username != null && username.endsWith("(示例)"))
                        || (password != null && password.endsWith("(示例)"))) {
                    return;
                }

                AccountType accountType = parseAccountType(accountTypeStr);
                boolean overwrite = "是".equals(overwriteStr) || "true".equalsIgnoreCase(overwriteStr) || "1".equals(overwriteStr);

                result.add(new ImportRow(num, ip, username, password, accountType, overwrite, labels));
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
                // no-op
            }
        }).sheet().doRead();

        return result;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static AccountType parseAccountType(String s) {
        if (s == null) return null;
        try {
            return AccountType.valueOf(s.trim().toUpperCase());
        } catch (Exception e) {
            return null;
        }
    }
}
