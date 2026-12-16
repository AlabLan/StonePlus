package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.host.entity.AccountExportScope;
import io.github.alablan.stoneplus.host.service.impl.AccountExportService;
import io.github.alablan.stoneplus.host.service.impl.AccountExportExcelTemplate;
import com.alibaba.excel.EasyExcel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/**
 * 账号导出 Controller — 单端点三范围: {@code GET /accounts/export?scope=}.
 * <p>
 * 范围见 {@link AccountExportScope} (failed / success / all); scope 为必填 String 参数,
 * 由 {@link #parseScope} fail-closed 解析 — 空白/未知值一律 400, 不猜默认值
 * (GlobalExceptionHandler 未兜底 MethodArgumentTypeMismatch, 枚举直收会把未知值变成 500).
 * <p>
 * <b>高敏接口</b>: 三种范围的导出文件都含明文密码, 权限与"查看密码"完全同口径
 * {@code @RequiresPermission("account:export")} (与 {@code /accounts/{id}/plain-password} 同档,
 * 种子挂 SENSITIVE_DATA). 审计以 INFO 日志留痕 (操作人 + 范围 + 行数),
 * 与平台现有敏感操作留痕方式一致.
 * <p>
 * 下载通道与 {@code AccountImportController.downloadTemplate} 同款:
 * EasyExcel 写 response 流 + Content-Disposition, 前端走 axios blob (token 在 header).
 * 文件名带 scope 片段 ({@code stone-plus-accounts-<failed|success|all>-<日期>.xlsx}),
 * 防止多批导出文件落地后分不清范围.
 *
 * @author Yanglf
 */
@Slf4j
@Tag(name = "账号导出")
@RestController
@RequestMapping("/accounts/export")
@RequiredArgsConstructor
@RequiresPermission("account:export")
public class AccountExportController {

    private final AccountExportService exportService;

    @Operation(summary = "导出账号 Excel (含明文密码, 高敏; scope=failed|success|all 必填, tz=展示时区, 缺省 UTC)")
    @GetMapping
    public void exportAccounts(@RequestParam String scope,
                               @RequestParam(required = false) String tz,
                               HttpServletResponse response) throws IOException {
        AccountExportScope range = parseScope(scope);
        List<List<String>> rows = exportService.loadRows(tz, range);

        String filename = URLEncoder.encode(
                "stone-plus-accounts-" + range.filenamePart() + "-" + LocalDate.now(ZoneOffset.UTC) + ".xlsx",
                StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);

        EasyExcel.write(response.getOutputStream())
                .head(AccountExportExcelTemplate.COLUMN_HEADERS)
                .registerWriteHandler(new AccountExportExcelTemplate())
                .sheet(range.getLabel())
                .doWrite(rows);

        // 高敏留痕: 与明文密码查询的既有口径一致 (平台无专门敏感操作审计表, INFO 日志为唯一现场)
        log.info("[账号导出] 操作人={} 导出 {} 账号 {} 个, 时区={}",
                OperatorUtils.currentUsername(), range.getLabel(), rows.size(), tz);
    }

    /** 请求参数 fail-closed 解析: null/空白/未知值一律 400, 不猜默认值 */
    private static AccountExportScope parseScope(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "缺少必填参数: scope");
        }
        try {
            return AccountExportScope.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "未知导出范围: " + raw + " (可选 failed / success / all)");
        }
    }
}
