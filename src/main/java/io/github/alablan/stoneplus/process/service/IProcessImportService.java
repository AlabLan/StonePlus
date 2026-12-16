package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.process.entity.ProcessImportRow;
import io.github.alablan.stoneplus.process.entity.ProcessImportTask;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 服务纳管批量导入服务 (一期: 导入建草稿).
 * <p>
 * 流程与账号导入 ({@code IAccountImportService}) 同构: 下载模板 → 上传 →
 * 逐行解析校验 → 建草稿 (复用 {@link IProcessManagedService#create} 全部业务校验) →
 * 行结果落库. 差异: 一期无 SSH / 无异步 — 纯 DB 操作同步完成, HTTP 返回时
 * 任务已到终态 (异步在二期「批量特征匹配+绑定」引入 task 系统时才需要).
 *
 * @author Yanglf
 */
public interface IProcessImportService {

    /**
     * 上传 Excel 同步导入 (解析 + 逐行建草稿 + 行结果落库).
     *
     * @param file     上传的 xlsx 文件
     * @param fileName 原始文件名 (结果展示用)
     * @return 已到终态的导入任务
     */
    ProcessImportTask submit(MultipartFile file, String fileName);

    /** 导入任务分页 (按创建时间倒序, 前端从列表拿 taskId) */
    PageResult<ProcessImportTask> listAll(PageQuery query);

    /** 某次导入的行结果 (按行号升序) */
    List<ProcessImportRow> listRows(String taskId);
}
