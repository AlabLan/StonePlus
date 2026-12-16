package io.github.alablan.stoneplus.process.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.process.dto.ProcessImportRowVO;
import io.github.alablan.stoneplus.process.dto.ProcessImportTaskVO;
import io.github.alablan.stoneplus.process.entity.ProcessImportRow;
import io.github.alablan.stoneplus.process.entity.ProcessImportTask;
import io.github.alablan.stoneplus.process.service.IProcessImportService;
import io.github.alablan.stoneplus.process.service.impl.ProcessImportTemplate;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.write.metadata.WriteSheet;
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
 * 服务纳管批量导入 Controller (一期: 导入建草稿).
 * <p>
 * 模板下载 (Excel, 双 sheet) → 用户填表 → 上传 (同步处理, 纯 DB 秒级) →
 * 查看任务/行结果. 二期在此包上扩展「自动特征匹配+绑定」选项 (走 task 系统).
 *
 * @author Yanglf
 */
@Tag(name = "服务导入")
@RestController
@RequestMapping("/process/import")
@RequiredArgsConstructor
@RequiresPermission("process:operate")
public class ProcessImportController {

    private final IProcessImportService importService;

    @Operation(summary = "下载 Excel 模板 (含入口模式下拉框 + 填写说明 sheet)")
    @GetMapping("/template")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        String filename = URLEncoder.encode("stone-plus-process-import-template.xlsx",
                StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);

        // 双 sheet: 数据页 (表头 + 示例行 + 下拉) + 说明页 (纯文本, 无表头)
        try (ExcelWriter writer = EasyExcel.write(response.getOutputStream()).build()) {
            WriteSheet dataSheet = EasyExcel.writerSheet(0, "服务导入")
                    .head(ProcessImportTemplate.COLUMN_HEADERS)
                    .registerWriteHandler(new ProcessImportTemplate())
                    .build();
            writer.write(ProcessImportTemplate.SAMPLE_ROW, dataSheet);

            WriteSheet guideSheet = EasyExcel.writerSheet(1, "填写说明")
                    .needHead(false)
                    .build();
            writer.write(ProcessImportTemplate.INSTRUCTIONS, guideSheet);
        }
    }

    @Operation(summary = "上传 Excel 导入 (同步处理, 返回终态任务)")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ProcessImportTaskVO> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(toTaskVO(importService.submit(file, file.getOriginalFilename())));
    }

    @Operation(summary = "列出所有导入任务 (按创建时间倒序, 前端从列表拿 taskId)")
    @GetMapping
    public Result<PageResult<ProcessImportTaskVO>> listAll(PageQuery query) {
        PageResult<ProcessImportTask> page = importService.listAll(query);
        return Result.ok(page.map(ProcessImportController::toTaskVO));
    }

    @Operation(summary = "查某个任务的行结果 (taskId 从 listAll 拿)")
    @GetMapping("/{taskId}/rows")
    public Result<List<ProcessImportRowVO>> listRows(@PathVariable String taskId) {
        return Result.ok(importService.listRows(taskId).stream()
                .map(ProcessImportController::toRowVO)
                .toList());
    }

    // ============== DTO 转换 ==============

    private static ProcessImportTaskVO toTaskVO(ProcessImportTask t) {
        return new ProcessImportTaskVO(
                t.getId(),
                t.getStatus(),
                t.getTotalRows(),
                t.getSuccessCount(),
                t.getSkipCount(),
                t.getFailCount(),
                t.getAutoMatch(),
                t.getFileName(),
                t.getOperator(),
                t.getCreateTime(),
                t.getFinishedAt()
        );
    }

    private static ProcessImportRowVO toRowVO(ProcessImportRow r) {
        return new ProcessImportRowVO(
                r.getId(),
                r.getRowNum(),
                r.getIp(),
                r.getUsername(),
                r.getServiceName(),
                r.getEntryMode(),
                r.getStatus(),
                r.getErrorMessage(),
                r.getWarningMessage(),
                r.getHostId(),
                r.getAccountId(),
                r.getProcessId(),
                r.getBindTaskId(),
                r.getCreateTime()
        );
    }
}
