package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.account.AccountCheckLogVO;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordBatchRequest;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordGenerateRequest;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordGenerateResponse;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordLogVO;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordRequest;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveRequest;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveResponse;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordTarget;
import io.github.alablan.stoneplus.host.dto.account.ResetExpiryLogVO;
import io.github.alablan.stoneplus.host.dto.operation.AccountIdListFilterRequest;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.entity.ResetExpiryLog;
import io.github.alablan.stoneplus.host.ops.changepassword.PasswordGeneratorService;
import io.github.alablan.stoneplus.host.ops.changepassword.PasswordPolicy;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.IAccountHistoryService;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IResetExpiryLogService;
import io.github.alablan.stoneplus.host.service.impl.ChangePasswordExcelTemplate;
import io.github.alablan.stoneplus.support.ItemTableConstants;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.AccountCheckItem;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.mapper.AccountCheckItemMapper;
import io.github.alablan.stoneplus.task.service.TaskService;
import com.alibaba.excel.EasyExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 账号操作 Controller - SSH Operation 业务包装.
 * <p>
 * <b>URL 三段式</b> (单 / 批 / 全):
 * <ul>
 *   <li>checkSsh: {@code /{id}/check} 单, {@code /check/batch} 批, {@code /check/all} 全</li>
 *   <li>getExpireTime: {@code /{id}/check-expire} 单, {@code /check-expire/batch} 批, {@code /check-expire/all} 全</li>
 * </ul>
 * 全部走 {@link IAccountOperationService#submitCheck} / {@link IAccountOperationService#submitExpire}
 * 单一异步入口; 触发原因由 service 层选择, 与 URL 形态无关.
 *
 * @author Yanglf
 */
@Tag(name = "账号操作")
@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
@RequiresPermission("account:view")
public class AccountOperationController {

    private final IAccountOperationService operationService;
    private final IAccountHistoryService historyService;
    private final IResetExpiryLogService resetExpiryLogService;
    private final TaskService taskService;
    private final AccountCheckItemMapper accountCheckItemMapper;
    /**
     * 注入 op bean, 反查时直接调 {@code op.name()} 拿到持久化层使用的 op 名字符串 —
     * 业务侧不维护额外的 op 名常量, 改 op 名字也只改 op 实现类一处.
     */
    private final CheckSshOperation checkSshOp;
    private final GetExpireTimeOperation getExpireTimeOp;
    private final ResetExpiryOperation resetExpiryOp;
    /** 库里改密的审计读写 (change_password_log; 单表多源, 任务详情与账号历史共用) */
    private final IChangePasswordLogService changePasswordLogService;
    /** 密码生成器 (无状态; 生成即自校验, 保证产出必过 PasswordPolicy) */
    private final PasswordGeneratorService passwordGeneratorService;
    /** 预览导出的老密码解密 (服务端即用即弃) */
    private final HostCredentialService credentialService;
    /** 预览导出的账号信息 (ip / username / accountType) */
    private final IHostAccountService accountService;

    // ============== checkSsh ==============

    @Operation(summary = "单个账号 checkSsh (异步)")
    @PostMapping("/{id}/check")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkSingle(@PathVariable String id) {
        return Result.ok(operationService.submitCheck(List.of(id), null, null, TaskTriggerReason.MANUAL_CHECK_SSH));
    }

    @Operation(summary = "批量 checkSsh (异步, body: {accountIds?, labelIds?, hostStatusFilter?})")
    @PostMapping("/check/batch")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkBatch(@RequestBody @Valid AccountIdListFilterRequest req) {
        return Result.ok(operationService.submitCheck(req.accountIds(), req.labelIds(), req.hostStatusFilter(), TaskTriggerReason.MANUAL_CHECK_SSH));
    }

    @Operation(summary = "全量 checkSsh (异步, body: {hostStatusFilter?})")
    @PostMapping("/check/all")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkAll(@RequestBody(required = false) AccountIdListFilterRequest req) {
        var filter = req != null ? req.hostStatusFilter() : null;
        return Result.ok(operationService.submitCheck(null, null, filter, TaskTriggerReason.MANUAL_CHECK_SSH));
    }

    // ============== checkSsh 反查入口 ==============

    @Operation(summary = "账号最近一次 checkSsh 任务 (反查; 找不到返回 30050)")
    @GetMapping("/{id}/last-check-task")
    public Result<TaskVO> lastCheckTask(@PathVariable String id) {
        return taskService.findLatestTaskByTarget(checkSshOp.name(), id)
                .map(Result::ok)
                .orElseThrow(() -> new BusinessException(ResultCode.TASK_NOT_FOUND,
                        "账号无 " + checkSshOp.name() + " 任务历史: id=" + id));
    }

    // ============== getExpireTime ==============

    @Operation(summary = "单个账号 getExpireTime (异步)")
    @PostMapping("/{id}/check-expire")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkExpireSingle(@PathVariable String id) {
        return Result.ok(operationService.submitExpire(List.of(id), null, null, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME));
    }

    @Operation(summary = "批量 getExpireTime (异步, body: {accountIds?, labelIds?, hostStatusFilter?})")
    @PostMapping("/check-expire/batch")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkExpireBatch(@RequestBody @Valid AccountIdListFilterRequest req) {
        return Result.ok(operationService.submitExpire(req.accountIds(), req.labelIds(), req.hostStatusFilter(), TaskTriggerReason.MANUAL_GET_EXPIRE_TIME));
    }

    @Operation(summary = "全量 getExpireTime (异步, body: {hostStatusFilter?})")
    @PostMapping("/check-expire/all")
    @RequiresPermission("account:ssh:check")
    public Result<TaskVO> checkExpireAll(@RequestBody(required = false) AccountIdListFilterRequest req) {
        var filter = req != null ? req.hostStatusFilter() : null;
        return Result.ok(operationService.submitExpire(null, null, filter, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME));
    }

    // ============== getExpireTime 反查入口 ==============

    @Operation(summary = "账号最近一次 getExpireTime 任务 (反查; 找不到返回 30050)")
    @GetMapping("/{id}/last-expire-task")
    public Result<TaskVO> lastExpireTask(@PathVariable String id) {
        return taskService.findLatestTaskByTarget(getExpireTimeOp.name(), id)
                .map(Result::ok)
                .orElseThrow(() -> new BusinessException(ResultCode.TASK_NOT_FOUND,
                        "账号无 " + getExpireTimeOp.name() + " 任务历史: id=" + id));
    }

    // ============== resetExpiry ==============

    @Operation(summary = "单个账号 resetExpiry (异步, 重置密码过期时间)")
    @PostMapping("/{id}/reset-expire")
    @RequiresPermission("account:password:reset-expiry")
    public Result<TaskVO> resetExpireSingle(@PathVariable String id) {
        return Result.ok(operationService.submitResetExpiry(List.of(id), null, null, TaskTriggerReason.MANUAL_RESET_EXPIRY));
    }

    @Operation(summary = "批量 resetExpiry (异步, body: {accountIds?, labelIds?, hostStatusFilter?})")
    @PostMapping("/reset-expire/batch")
    @RequiresPermission("account:password:reset-expiry")
    public Result<TaskVO> resetExpireBatch(@RequestBody @Valid AccountIdListFilterRequest req) {
        return Result.ok(operationService.submitResetExpiry(req.accountIds(), req.labelIds(), req.hostStatusFilter(), TaskTriggerReason.MANUAL_RESET_EXPIRY));
    }

    @Operation(summary = "全量 resetExpiry (异步, body: {hostStatusFilter?})")
    @PostMapping("/reset-expire/all")
    @RequiresPermission("account:password:reset-expiry")
    public Result<TaskVO> resetExpireAll(@RequestBody(required = false) AccountIdListFilterRequest req) {
        var filter = req != null ? req.hostStatusFilter() : null;
        return Result.ok(operationService.submitResetExpiry(null, null, filter, TaskTriggerReason.MANUAL_RESET_EXPIRY));
    }

    // ============== resetExpiry 反查入口 ==============

    @Operation(summary = "账号最近一次 resetExpiry 任务 (反查; 找不到返回 30050)")
    @GetMapping("/{id}/last-reset-task")
    public Result<TaskVO> lastResetTask(@PathVariable String id) {
        return taskService.findLatestTaskByTarget(resetExpiryOp.name(), id)
                .map(Result::ok)
                .orElseThrow(() -> new BusinessException(ResultCode.TASK_NOT_FOUND,
                        "账号无 " + resetExpiryOp.name() + " 任务历史: id=" + id));
    }

    // ============== 统一历史查询 ==============

    @Operation(summary = "账号历史 (type: LOGIN_CHECK / EXPIRE_QUERY, 分页; dateFrom/dateTo 按 check_time 过滤)")
    @GetMapping("/{id}/history")
    public Result<PageResult<AccountCheckLogVO>> history(
            @PathVariable String id,
            @RequestParam(defaultValue = "LOGIN_CHECK") CheckType type,
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) java.time.Instant dateFrom,
            @RequestParam(required = false) java.time.Instant dateTo) {
        if (limit != null) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "?limit 参数已废弃, 请用 ?current=&size= 分页");
        }
        PageResult<HostAccountCheckLog> page = historyService.pageByAccountAndType(
                id, type, current, size, dateFrom, dateTo);
        return Result.ok(page.map(AccountOperationController::toLogVO));
    }

    @Operation(summary = "账号密码延期历史 (reset_expiry_log, 分页; dateFrom/dateTo 按 create_time 过滤)")
    @GetMapping("/{id}/reset-expiry-history")
    public Result<PageResult<ResetExpiryLogVO>> resetExpiryHistory(
            @PathVariable String id,
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) java.time.Instant dateFrom,
            @RequestParam(required = false) java.time.Instant dateTo) {
        PageResult<ResetExpiryLog> page = resetExpiryLogService.pageByAccount(
                id, current, size, dateFrom, dateTo);
        return Result.ok(page.map(AccountOperationController::toResetExpiryLogVO));
    }

    // ============== check-items 子项查询 ==============

    @Operation(summary = "账号检查子项列表 (按 taskId 分页, 不含 commandLog; 支持 success/ip/category 过滤)")
    @GetMapping("/check-items")
    public Result<PageResult<AccountCheckItem>> listCheckItemsByTask(
            @RequestParam String taskId,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) String category,
            PageQuery query) {
        LambdaQueryWrapper<AccountCheckItem> wrapper = new LambdaQueryWrapper<AccountCheckItem>()
                .select(AccountCheckItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                .eq(AccountCheckItem::getTaskId, taskId)
                .eq(success != null, AccountCheckItem::getSuccess, success)
                .like(ip != null && !ip.isBlank(), AccountCheckItem::getIp, ip)
                .eq(category != null && !category.isBlank(), AccountCheckItem::getCategory, category)
                .orderByDesc(AccountCheckItem::getCreateTime);
        Page<AccountCheckItem> page = accountCheckItemMapper.selectPage(query.toMybatisPage(), wrapper);
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "账号检查子项列表 (按 accountId 分页, 不含 commandLog)")
    @GetMapping("/{id}/check-items")
    public Result<PageResult<AccountCheckItem>> listCheckItemsByAccount(
            @PathVariable String id,
            PageQuery query) {
        Page<AccountCheckItem> page = accountCheckItemMapper.selectPage(
                query.toMybatisPage(),
                new LambdaQueryWrapper<AccountCheckItem>()
                        .select(AccountCheckItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                        .eq(AccountCheckItem::getAccountId, id)
                        .orderByDesc(AccountCheckItem::getCreateTime));
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "账号检查子项详情 (含 commandLog)")
    @GetMapping("/check-items/{itemId}")
    public Result<AccountCheckItem> getCheckItem(@PathVariable String itemId) {
        AccountCheckItem item = accountCheckItemMapper.selectById(itemId);
        if (item == null) {
            throw new BusinessException(ResultCode.TASK_ITEM_NOT_FOUND,
                    "账号检查子项不存在: " + itemId);
        }
        return Result.ok(item);
    }

    // ============== changePassword (主机侧改密, SPEC_CHANGE_PASSWORD) ==============
    //
    // 权限: 全部方法级收紧为 {ADMIN, POWER_USER} (D10 / D16) ——
    //   改密 = "明文查看的写版": 能查明文密码的人本来就能拿旧密码去改, 因此与 plain-password 同口径;
    //   USER 角色不开放 (仍保留 resetExpiry 等不改密码的操作权限).

    @Operation(summary = "改密目标预解析 (向导 Step1 快捷选择 / Step3 预检; 纯 DB, 无副作用)")
    @PostMapping("/change-password/resolve")
    @RequiresPermission("account:password:change")
    public Result<ChangePasswordResolveResponse> resolveChangePasswordTargets(
            @RequestBody(required = false) ChangePasswordResolveRequest req) {
        return Result.ok(operationService.resolveChangePasswordTargets(req));
    }

    @Operation(summary = "生成新密码 (无状态; 产出必过密码策略)")
    @PostMapping("/change-password/generate")
    @RequiresPermission("account:password:change")
    public Result<ChangePasswordGenerateResponse> generatePasswords(
            @RequestBody(required = false) ChangePasswordGenerateRequest req) {
        int count = req != null && req.count() != null ? req.count() : 1;
        return Result.ok(new ChangePasswordGenerateResponse(
                passwordGeneratorService.generate(count), PasswordPolicy.describe()));
    }

    @Operation(summary = "单台改密 (异步, 主机侧 chpasswd + shadow 指纹校验)")
    @PostMapping("/{id}/change-password")
    @RequiresPermission("account:password:change")
    public Result<TaskVO> changePasswordSingle(@PathVariable String id,
                                              @RequestBody @Valid ChangePasswordRequest req) {
        return Result.ok(operationService.submitChangePassword(
                List.of(new ChangePasswordTarget(id, req.newPassword())),
                TaskTriggerReason.MANUAL_HOST_CHANGE_PASSWORD));
    }

    @Operation(summary = "批量改密 (异步, body: {targets:[{accountId,newPassword}]})")
    @PostMapping("/change-password/batch")
    @RequiresPermission("account:password:change")
    public Result<TaskVO> changePasswordBatch(@RequestBody @Valid ChangePasswordBatchRequest req) {
        return Result.ok(operationService.submitChangePassword(
                req.targets(), TaskTriggerReason.MANUAL_HOST_CHANGE_PASSWORD));
    }

    /**
     * 改密预览 Excel (含明文新密码) —— Step3 的"留档"动作.
     * <p>
     * 琥珀警告条那句"此操作不可撤销, 请先导出 Excel 留存新密码"指向的就是本端点:
     * 逐个生成不同密码时, 这是唯一能一次性拿到全部明文的机会.
     * <p>
     * 与 {@code /batch} <b>同构复用校验</b> (同一个 {@code normalizeAndValidatePasswords}) ——
     * 导出的必须就是将要执行的那份, 否则留档留了个假的.
     */
    @Operation(summary = "改密预览 Excel 导出 (含明文新密码; 服务端即用即弃)")
    @PostMapping("/change-password/export-preview")
    @RequiresPermission("account:password:change")
    public void exportPreview(@RequestBody @Valid ChangePasswordBatchRequest req,
                              HttpServletResponse response) throws IOException {
        List<ChangePasswordExcelTemplate.PreviewRow> rows = buildPreviewRows(req);
        if (rows.isEmpty()) {
            throw new BusinessException(ResultCode.CHANGE_PASSWORD_EXPORT_EMPTY);
        }
        String filename = "改密预览_"
                + DateTimeFormatter.ofPattern("yyyyMMddHHmm").format(LocalDateTime.now()) + ".xlsx";
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        // RFC 5987 兼容写法: URLEncoder 后放 filename=, 前端 parseFilename 两种都能解
        response.setHeader("Content-Disposition",
                "attachment; filename=" + URLEncoder.encode(filename, StandardCharsets.UTF_8));

        // 不注册 WriteHandler: 预览表没有下拉框/示例行, 只要表头 + 数据 (与导入模板刻意不同)
        EasyExcel.write(response.getOutputStream())
                .head(ChangePasswordExcelTemplate.COLUMN_HEADERS)
                .sheet("改密预览")
                .doWrite(ChangePasswordExcelTemplate.rows(rows));
    }

    @Operation(summary = "账号改密历史 (change_password_log, 含主机侧改密与库内编辑两个来源; 分页; dateFrom/dateTo 按 create_time 过滤)")
    @GetMapping("/{id}/change-password-history")
    @RequiresPermission("account:password:change")
    public Result<PageResult<ChangePasswordLogVO>> changePasswordHistory(
            @PathVariable String id,
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) java.time.Instant dateFrom,
            @RequestParam(required = false) java.time.Instant dateTo) {
        PageResult<ChangePasswordLog> page = changePasswordLogService.pageByAccount(
                id, current, size, dateFrom, dateTo);
        return Result.ok(page.map(ChangePasswordLogVO::from));
    }

    @Operation(summary = "改密子项列表 (按 taskId 分页, 不含命令记录与两列密文)")
    @GetMapping("/change-password/items")
    @RequiresPermission("account:password:change")
    public Result<PageResult<ChangePasswordLogVO>> listChangePasswordItems(
            @RequestParam String taskId,
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(changePasswordLogService.pageByTask(taskId, current, size)
                .map(ChangePasswordLogVO::from));
    }

    @Operation(summary = "改密子项详情 (含命令记录; 仍不含两列密文)")
    @GetMapping("/change-password/items/{itemId}")
    @RequiresPermission("account:password:change")
    public Result<ChangePasswordLogVO> getChangePasswordItem(@PathVariable String itemId) {
        var log = changePasswordLogService.detail(itemId);
        if (log == null) {
            throw new BusinessException(ResultCode.TASK_ITEM_NOT_FOUND, "改密子项不存在: " + itemId);
        }
        return Result.ok(ChangePasswordLogVO.from(log));
    }

    /**
     * 组装预览导出行 (列序见 {@link ChangePasswordExcelTemplate#COLUMN_HEADERS}).
     * <p>
     * 三处取值口径:
     * <ul>
     *   <li>新密码 — 走与提交<b>完全相同</b>的规整 + 策略校验, 导出即所得</li>
     *   <li>老密码 — 服务端解密 {@code host_account.password}; 解不开 (密文损坏 / AES key 变过)
     *       时留空并把原因写进批注列, <b>不阻塞导出</b> —— 这次导出的价值在新密码, 老密码只是参照</li>
     *   <li>账号不存在 — 同样留空 + 批注 (宽容, 不 500: 用户可能是在页面停留期间删了账号)</li>
     * </ul>
     */
    private List<ChangePasswordExcelTemplate.PreviewRow> buildPreviewRows(ChangePasswordBatchRequest req) {
        Map<String, String> plainByAccountId =
                operationService.normalizeAndValidatePasswords(req.targets());
        List<String> ids = req.targets().stream().map(ChangePasswordTarget::accountId).toList();
        Map<String, HostAccount> accountById = accountService.listByIds(ids).stream()
                .collect(Collectors.toMap(HostAccount::getId, a -> a, (a, b) -> a, LinkedHashMap::new));

        List<ChangePasswordExcelTemplate.PreviewRow> rows = new ArrayList<>(req.targets().size());
        for (ChangePasswordTarget t : req.targets()) {
            String newPassword = plainByAccountId.get(t.accountId());
            HostAccount a = accountById.get(t.accountId());
            if (a == null) {
                rows.add(new ChangePasswordExcelTemplate.PreviewRow(
                        null, null, null, null, newPassword, "账号不存在, 该行不会被提交执行"));
                continue;
            }
            String oldPlain = credentialService.decrypt(a.getPassword());
            String note = oldPlain == null ? "老密码无法从平台解密 (密文损坏或 AES key 变过), 仅作留档参考" : "";
            rows.add(new ChangePasswordExcelTemplate.PreviewRow(
                    a.getIp(),
                    a.getUsername(),
                    a.getAccountType() != null ? a.getAccountType().name() : null,
                    oldPlain,
                    newPassword,
                    note));
        }
        return rows;
    }

    // ============== 私有工具 ==============

    private static AccountCheckLogVO toLogVO(HostAccountCheckLog log) {
        return new AccountCheckLogVO(
                log.getId(),
                log.getCheckType(),
                log.getCheckTime(),
                log.getResult(),
                log.getCategory(),
                log.getMessage(),
                log.getExpireTime(),
                log.getCreateTime()
        );
    }

    private static ResetExpiryLogVO toResetExpiryLogVO(ResetExpiryLog log) {
        return new ResetExpiryLogVO(
                log.getId(),
                log.getCreateTime(),
                log.getAccountId(),
                log.getExecutorAccountId(),
                log.getResult() != null ? log.getResult().name() : null,
                log.getCategory() != null ? log.getCategory().name() : null,
                log.getStrategy(),
                log.getMessage(),
                log.getBeforeExpireTime(),
                log.getBeforeNeverExpire(),
                log.getAfterExpireTime(),
                log.getAfterNeverExpire()
        );
    }
}
