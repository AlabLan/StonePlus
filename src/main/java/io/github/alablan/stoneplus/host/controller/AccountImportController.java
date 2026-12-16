package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.host.dto.importtask.AccountImportRowVO;
import io.github.alablan.stoneplus.host.dto.importtask.AccountImportTaskVO;
import io.github.alablan.stoneplus.host.entity.AccountImportRow;
import io.github.alablan.stoneplus.host.entity.AccountImportTask;
import io.github.alablan.stoneplus.host.service.IAccountImportService;
import io.github.alablan.stoneplus.host.service.impl.AccountExcelTemplate;
import com.alibaba.excel.EasyExcel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 账号批量导入 Controller.
 * <p>
 * 模板下载 (Excel) → 用户填表 → 上传 (异步) → 轮询任务状态.
 *
 * @author Yanglf
 */
@Tag(name = "账号导入")
@RestController
@RequestMapping("/accounts/import")
@RequiredArgsConstructor
@RequiresPermission("account:import")
public class AccountImportController {

    private final IAccountImportService importService;

    @Operation(summary = "下载 Excel 模板 (含数据验证下拉框)")
    @GetMapping("/template")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        String filename = URLEncoder.encode("stone-plus-account-template.xlsx", StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);

        // 5 列表头 + 1 行示例 (与 AccountExcelTemplate 共享契约, 防止模板/测试漂移)
        EasyExcel.write(response.getOutputStream())
                .head(AccountExcelTemplate.COLUMN_HEADERS)
                .registerWriteHandler(new AccountExcelTemplate())
                .sheet("账号导入")
                .doWrite(AccountExcelTemplate.SAMPLE_ROW);
    }

    @Operation(summary = "上传 Excel 异步导入, 立即返回 taskId")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<AccountImportTaskVO> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(toTaskVO(importService.submit(file, file.getOriginalFilename())));
    }

    @Operation(summary = "列出所有导入任务 (按创建时间倒序, 前端从列表拿 taskId, 不需本地存储)")
    @GetMapping
    public Result<PageResult<AccountImportTaskVO>> listAll(PageQuery query) {
        PageResult<AccountImportTask> page = importService.listAll(query);
        return Result.ok(page.map(AccountImportController::toTaskVO));
    }

    @Operation(summary = "查某个任务的行结果 (taskId 从 listAll 拿)")
    @GetMapping("/{taskId}/rows")
    public Result<List<AccountImportRowVO>> listRows(@PathVariable String taskId) {
        return Result.ok(importService.listRows(taskId).stream()
                .map(AccountImportController::toRowVO)
                .toList());
    }

    // ============== DTO 转换 ==============

    private static AccountImportTaskVO toTaskVO(AccountImportTask t) {
        return new AccountImportTaskVO(
                t.getId(),
                t.getStatus(),
                t.getTotalRows(),
                t.getSuccessCount(),
                t.getOverwriteCount(),
                t.getFailCount(),
                t.getFileName(),
                t.getOperator(),
                t.getCreateTime(),
                t.getFinishedAt()
        );
    }

    private static AccountImportRowVO toRowVO(AccountImportRow r) {
        return new AccountImportRowVO(
                r.getId(),
                r.getRowNum(),
                r.getIp(),
                r.getUsername(),
                r.getAccountType(),
                r.getOverwrite(),
                r.getStatus(),
                r.getErrorMessage(),
                r.getHostCreated(),
                r.getAccountId(),
                r.getCreateTime()
        );
    }
}
