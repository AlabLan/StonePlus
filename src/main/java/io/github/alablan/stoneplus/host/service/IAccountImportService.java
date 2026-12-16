package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.AccountImportRow;
import io.github.alablan.stoneplus.host.entity.AccountImportTask;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 账号批量导入服务.
 * <p>
 * 单阶段异步:
 * <ul>
 *   <li>{@code processStage1}: 解析 Excel, 加密密码, INSERT/UPDATE host_account, 写 account_import_row, 完成主任务</li>
 *   <li>stage 1 完成后通过 {@link OpOrchestrationHelper#afterImport} fan-out 到 3 类 op task:
 *       checkSsh + getExpireTime (新+覆盖账号) + collectHostInfo (新 host)</li>
 * </ul>
 * <p>
 * 账号过期时间同步走通用任务系统, 不再有 stage 2 同步遍历.
 *
 * @author Yanglf
 */
public interface IAccountImportService {

    /**
     * 提交导入任务 (同步解析 + 立即返回 taskId).
     * <p>
     * Controller 端调用, 实际入库在 {@code importExecutor} 异步执行.
     */
    AccountImportTask submit(MultipartFile file, String fileName);

    /**
     * 列出所有导入任务 (按创建时间倒序).
     * <p>
     * 分页由 query 控制.
     */
    PageResult<AccountImportTask> listAll(PageQuery query);

    /** 查任务所有行结果 (taskId 从 listAll 拿) */
    List<AccountImportRow> listRows(String taskId);

    /**
     * 阶段 1: 解析 + 入库, 末尾调 {@link OpOrchestrationHelper#afterImport} fan-out.
     * <p>
     * {@code @Async("importExecutor")} 内部调用, 不对外暴露.
     */
    void processStage1(String taskId, List<ImportRow> rows);

    /**
     * 导入单行数据载体 (DTO, 不入 DB).
     * <p>
     * {@code labels} 为已拆分的标签名列表 (分号分隔列, 2026-10-13 新增);
     * 空/无标签 = 该行不打标签, 覆盖行不得据此清空已有标签.
     */
    record ImportRow(
            int rowNum,
            String ip,
            String username,
            String password,
            io.github.alablan.stoneplus.host.entity.AccountType accountType,
            boolean overwrite,
            List<String> labels
    ) {

        /** 兼容无标签列调用方的便捷构造 (测试/旧调用), 标签恒为空列表 */
        public ImportRow(int rowNum, String ip, String username, String password,
                         io.github.alablan.stoneplus.host.entity.AccountType accountType,
                         boolean overwrite) {
            this(rowNum, ip, username, password, accountType, overwrite, List.of());
        }
    }
}
