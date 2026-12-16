package io.github.alablan.stoneplus.distribution.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.distribution.dto.FileDistImportResultVO;
import io.github.alablan.stoneplus.distribution.dto.FileDistPreflightResultVO;
import io.github.alablan.stoneplus.distribution.dto.FileDistRowDetailVO;
import io.github.alablan.stoneplus.distribution.dto.FileDistRowVO;
import io.github.alablan.stoneplus.distribution.dto.FileDistTaskVO;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.distribution.service.FileDistExecuteService;
import io.github.alablan.stoneplus.distribution.service.FileDistImportService;
import io.github.alablan.stoneplus.distribution.service.FileDistPreflightService;
import io.github.alablan.stoneplus.distribution.support.FileDistTemplate;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.write.metadata.WriteSheet;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 文件分发 Controller (SPEC_FILE_DISTRIBUTION §7) — /file-dist/* 全自立门户,
 * 前端不碰 /tasks/* (§0.10: 与通用 task 系统完全解耦).
 *
 * @author Yanglf
 */
@Tag(name = "文件分发")
@RestController
@RequestMapping("/file-dist")
@RequiredArgsConstructor
@RequiresPermission("filedist:view")
public class FileDistController {

    private final FileDistTaskMapper taskMapper;
    private final FileDistItemMapper itemMapper;
    private final FileDistImportService importService;
    private final FileDistPreflightService preflightService;
    private final FileDistExecuteService executeService;

    @Operation(summary = "下载 Excel 模板 (双 sheet: 数据页含 4 个下拉列 + 填写说明)")
    @GetMapping("/template")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        String filename = URLEncoder.encode("stone-plus-file-dist-template.xlsx", StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);

        try (ExcelWriter writer = EasyExcel.write(response.getOutputStream()).build()) {
            WriteSheet dataSheet = EasyExcel.writerSheet(0, "文件分发")
                    .head(FileDistTemplate.COLUMN_HEADERS)
                    .registerWriteHandler(new FileDistTemplate())
                    .build();
            writer.write(FileDistTemplate.SAMPLE_ROWS, dataSheet);

            WriteSheet guideSheet = EasyExcel.writerSheet(1, "填写说明")
                    .needHead(false)
                    .build();
            writer.write(FileDistTemplate.INSTRUCTIONS, guideSheet);
        }
    }

    @Operation(summary = "上传 Excel 解析生成草稿 (不带 draftId=新建; 带 draftId=覆盖该草稿; taskName 选填)")
    @PostMapping("/import")
    @RequiresPermission("filedist:operate")
    public Result<FileDistImportResultVO> importExcel(@RequestParam("file") MultipartFile file,
                                                      @RequestParam(value = "draftId", required = false) String draftId,
                                                      @RequestParam(value = "taskName", required = false) String taskName) {
        String fileName = file.getOriginalFilename();
        String name = normalizeTaskName(taskName);
        FileDistImportService.FileDistImportResult result = draftId == null
                ? importService.createDraft(file, fileName, name)
                : importService.overrideDraft(draftId, file, fileName, name);
        return Result.ok(new FileDistImportResultVO(result.taskId(), result.rowCount(),
                result.validCount(), result.invalidCount()));
    }

    @Operation(summary = "任务分页列表")
    @GetMapping("/tasks")
    public Result<PageResult<FileDistTaskVO>> listTasks(PageQuery query,
                                                        @RequestParam(value = "status", required = false) String status) {
        LambdaQueryWrapper<FileDistTask> wrapper = new LambdaQueryWrapper<FileDistTask>()
                .eq(status != null && !status.isBlank(), FileDistTask::getStatus, status)
                .orderByDesc(FileDistTask::getCreateTime);
        PageResult<FileDistTask> page = PageResult.of(taskMapper.selectPage(query.toMybatisPage(), wrapper));
        return Result.ok(page.map(FileDistController::toTaskVO));
    }

    @Operation(summary = "任务详情 (状态 + 行数汇总 + 预检状态 + 计时)")
    @GetMapping("/{taskId}")
    public Result<FileDistTaskVO> getTask(@PathVariable String taskId) {
        FileDistTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.FILE_DIST_TASK_NOT_FOUND);
        }
        return Result.ok(toTaskVO(task));
    }

    @Operation(summary = "DRAFT 预检 (同步秒级, 结果标到行上)")
    @PostMapping("/{taskId}/preflight")
    @RequiresPermission("filedist:operate")
    public Result<FileDistPreflightResultVO> preflight(@PathVariable String taskId) {
        FileDistPreflightService.FileDistPreflight r = preflightService.preflight(taskId);
        return Result.ok(new FileDistPreflightResultVO(r.passCount(), r.failCount(), r.noteCount()));
    }

    @Operation(summary = "行集列表 (分页, status 过滤; 含阶段与传输进度)")
    @GetMapping("/{taskId}/rows")
    public Result<PageResult<FileDistRowVO>> listRows(@PathVariable String taskId, PageQuery query,
                                                      @RequestParam(value = "status", required = false) String status) {
        requireTask(taskId);
        LambdaQueryWrapper<FileDistItem> wrapper = new LambdaQueryWrapper<FileDistItem>()
                .eq(FileDistItem::getTaskId, taskId)
                .eq(status != null && !status.isBlank(), FileDistItem::getStatus, status)
                .orderByAsc(FileDistItem::getRowNum);
        PageResult<FileDistItem> page = PageResult.of(itemMapper.selectPage(query.toMybatisPage(), wrapper));
        return Result.ok(page.map(FileDistController::toRowVO));
    }

    @Operation(summary = "提交执行 (需已预检; 存在无效行时 body 传 confirmSkip=true)")
    @PostMapping("/{taskId}/submit")
    @RequiresPermission("filedist:operate")
    public Result<Void> submit(@PathVariable String taskId,
                               @RequestBody(required = false) Map<String, Object> body) {
        boolean confirmSkip = body != null && Boolean.TRUE.equals(body.get("confirmSkip"));
        executeService.submit(taskId, confirmSkip);
        return Result.ok(null);
    }

    @Operation(summary = "行详情 (含命令日志 JSON + 备份路径)")
    @GetMapping("/{taskId}/rows/{itemId}")
    public Result<FileDistRowDetailVO> getRow(@PathVariable String taskId, @PathVariable String itemId) {
        requireTask(taskId);
        FileDistItem item = itemMapper.selectById(itemId);
        if (item == null || !taskId.equals(item.getTaskId())) {
            throw new BusinessException(ResultCode.FILE_DIST_ROW_NOT_FOUND);
        }
        return Result.ok(new FileDistRowDetailVO(toRowVO(item), item.getCommandLog()));
    }

    /**
     * 取消任务 — <b>协作式软停, 前端 UI 已撤下入口 (2026-10-16)</b>.
     * <p>
     * 语义: 排队行真取消 (从未获得许可); 在途行靠传输循环的逐块自查点退出
     * (活跃传输亚秒级停止), 但<b>完全停顿的 socket 不会 interrupt</b> (自查方案
     * 固有边界, RowExecutor 类注释), 只能等 TCP 自行放弃 — "点了取消却还在跑"
     * 的观感会误导用户, 故 UI 不暴露. 端点保留仅供运维兜底 (脚本/排障直调).
     */
    @Deprecated
    @Operation(summary = "取消任务 (协作式软停; UI 已撤下入口, 仅供运维兜底直调)",
            description = "排队行立即取消; 在途行在下一个自查点 (单块传输边界) 停止; "
                    + "完全停顿的连接需等 TCP 超时。前端不暴露此入口。")
    @PostMapping("/{taskId}/cancel")
    @RequiresPermission("filedist:operate")
    public Result<Void> cancel(@PathVariable String taskId) {
        executeService.cancel(taskId);
        return Result.ok(null);
    }

    @Operation(summary = "删除任务 (仅草稿/终态; 主表 + 行集一并删)")
    @DeleteMapping("/{taskId}")
    @RequiresPermission("filedist:operate")
    public Result<Void> delete(@PathVariable String taskId) {
        FileDistTask task = requireTask(taskId);
        if (task.getStatus() != io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus.DRAFT
                && !task.getStatus().isTerminal()) {
            throw new BusinessException(ResultCode.FILE_DIST_INVALID_STATE,
                    "执行中的任务不能删除, 请先取消并等待任务结束");
        }
        itemMapper.delete(new LambdaQueryWrapper<FileDistItem>().eq(FileDistItem::getTaskId, taskId));
        taskMapper.deleteById(taskId);
        return Result.ok(null);
    }

    // ============== 辅助与转换 ==============

    /** 任务名称归一: trim; 空白 → null; 超长拒绝 (前端 maxlength 兜底, 这里防直调) */
    private static String normalizeTaskName(String taskName) {
        if (taskName == null || taskName.isBlank()) {
            return null;
        }
        String trimmed = taskName.strip();
        if (trimmed.length() > 128) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "任务名称最多 128 个字符");
        }
        return trimmed;
    }

    private FileDistTask requireTask(String taskId) {
        FileDistTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.FILE_DIST_TASK_NOT_FOUND);
        }
        return task;
    }

    private static FileDistTaskVO toTaskVO(FileDistTask t) {
        return new FileDistTaskVO(t.getId(), t.getStatus(), t.getUploadFileName(), t.getTaskName(), t.getOperator(),
                t.getRowCount(), t.getValidCount(), t.getInvalidCount(), t.getPreflightStatus(),
                t.getPreflightAt(), t.getSuccessCount(), t.getFailedCount(), t.getSkippedCount(),
                t.getCancelledCount(), t.getErrorMessage(), t.getStartedAt(), t.getFinishedAt(),
                t.getDurationMs(), t.getCreateTime());
    }

    private static FileDistRowVO toRowVO(FileDistItem r) {
        return new FileDistRowVO(r.getId(), r.getRowNum(), r.getSrcLocation(), r.getSrcType(),
                r.getSrcIp(), r.getSrcUsername(), r.getSrcPath(),
                r.getDstIp(), r.getDstUsername(), r.getDstPath(), r.getDstName(),
                r.getMkdirFlag(), r.getExistPolicy(), r.getPreCommand(), r.getPostCommand(),
                r.getStatus(), r.getStage(), r.getFailStage(), r.getErrorCategory(), r.getErrorMessage(),
                r.getSrcMd5(), r.getDstMd5(), r.getSrcFileSize(), r.getBytesTransferred(),
                r.getDstExists(), r.getDstParentExists(), r.getBackupPath(), r.getDurationMs());
    }
}
