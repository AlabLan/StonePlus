package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.account.AccountDetailVO;
import io.github.alablan.stoneplus.host.dto.account.AccountPasswordRequest;
import io.github.alablan.stoneplus.host.dto.account.CheckStatsVO;
import io.github.alablan.stoneplus.host.dto.account.HostAccountCreateRequest;
import io.github.alablan.stoneplus.host.dto.account.HostAccountUpdateRequest;
import io.github.alablan.stoneplus.host.dto.account.MatchStatus;
import io.github.alablan.stoneplus.host.dto.account.PlainPasswordListVO;
import io.github.alablan.stoneplus.host.dto.account.PlainPasswordVO;
import io.github.alablan.stoneplus.host.dto.account.QuickAccountCreateRequest;
import io.github.alablan.stoneplus.host.dto.account.ServiceBriefVO;
import io.github.alablan.stoneplus.host.dto.account.ServiceReferencedAccountVO;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.IAccountHistoryService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号管理顶层 Controller.
 * <p>
 * <strong>统一账号入口</strong>: 主机管理菜单的"账号 tab"和账号管理菜单的"账号列表"共用本 Controller.
 * <ul>
 *     <li>主机详情 → 账号 tab: {@code GET /accounts?hostId=X}</li>
 *     <li>主机详情 → 新增账号: {@code POST /accounts?hostId=X}</li>
 *     <li>账号管理 → 列表: {@code GET /accounts}</li>
 *     <li>账号管理 → 详情: {@code GET /accounts/{id}}</li>
 * </ul>
 * <p>
 * {@code hostId} 从 path 移到 query 的理由: 账号是一等实体, 没必要用 sub-resource 模式强绑 host.
 *
 * @author Yanglf
 */
@Tag(name = "账号管理")
@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
@RequiresPermission("account:view")
public class AccountController {

    private final IHostAccountService accountService;
    private final IHostService hostService;
    private final IAccountHistoryService historyService;
    private final HostCredentialService credentialService;

    @Operation(summary = "全局账号列表 (JOIN host 取 hostname/osType; lastCheckResult + lastCheckCategory 过滤最近 SSH 校验; labelMatch: ALL=同时含全部所选标签 / ANY=含任一, 默认 ANY 对齐历史 OR 语义)")
    @GetMapping
    public Result<PageResult<AccountDetailVO>> page(PageQuery query,
                                                      @RequestParam(required = false) String hostId,
                                                      @RequestParam(required = false) String ip,
                                                      @RequestParam(required = false) AccountType accountType,
                                                      @RequestParam(required = false) String keyword,
                                                      @RequestParam(required = false) CheckResult lastCheckResult,
                                                      @RequestParam(required = false) FailureCategory lastCheckCategory,
                                                      @RequestParam(required = false) List<String> labelIds,
                                                      @RequestParam(required = false, defaultValue = "ANY") LabelMatchMode labelMatch) {
        PageResult<HostAccount> page = accountService.page(query, hostId, ip, accountType, keyword, lastCheckResult, lastCheckCategory, labelIds, labelMatch);
        return Result.ok(toPageVO(page));
    }

    /**
     * 临期账号分页查询 (快过期 + 已过期).
     * <p>
     * 判定: {@code password_expire_time != NULL && <= now + days}; 基于最近一次 getExpireTime 快照.
     * 前端展示用; 勾选后走现有 {@code POST /accounts/reset-expire/batch} 批量延期.
     */
    @Operation(summary = "临期账号分页查询 (N 天内过期, 含已过期)")
    @GetMapping("/expiring")
    public Result<PageResult<AccountDetailVO>> pageExpiring(PageQuery query,
                                                            @RequestParam(defaultValue = "7") int days) {
        PageResult<HostAccount> page = accountService.pageExpiring(query, days);
        return Result.ok(toPageVO(page));
    }

    /**
     * 服务引用账号分页 (SPEC_SERVICE_REFERENCED_ACCOUNTS).
     * <p>
     * 先分页查被 process_managed 引用的账号（不排除 DISABLED 主机账号, D3）, 再直接复用
     * {@link #toPageVO} 既有状态填充（同一 latestExpireQuery 反查口径, D7 — 禁止复制拼字段）,
     * 最后批量查本页账号的引用服务聚合为 VO（防 N+1）。状态字段读 {@code row.account.*},
     * 与临期页判定函数同源。
     *
     * @param query    分页参数
     * @param onlyRisk true = 只留有风险账号 (对齐前端风险等级 1-5, 过滤等级 6 正常账号)
     */
    @Operation(summary = "服务引用账号分页 (被服务引用的账号; onlyRisk=只看有风险; 状态字段与 /accounts、/accounts/expiring 同口径)")
    @GetMapping("/service-referenced")
    public Result<PageResult<ServiceReferencedAccountVO>> pageServiceReferenced(
            PageQuery query,
            @RequestParam(defaultValue = "false") boolean onlyRisk) {
        PageResult<HostAccount> page = accountService.pageServiceReferenced(query, onlyRisk);
        PageResult<AccountDetailVO> accountPage = toPageVO(page);

        List<String> ids = accountPage.records() == null ? List.of()
                : accountPage.records().stream().map(AccountDetailVO::id).toList();
        Map<String, List<ServiceBriefVO>> servicesByAccount = accountService.mapServiceBriefsByAccountIds(ids);
        // 孤儿引用是页级信息 (前端页头 alert), 每行同口径下发
        List<ServiceBriefVO> orphanServices = accountService.listOrphanReferencedServices();

        return Result.ok(accountPage.map(account -> {
            List<ServiceBriefVO> services = servicesByAccount.getOrDefault(account.id(), List.of());
            return new ServiceReferencedAccountVO(
                    account,
                    countActiveServices(services),
                    services.size(),
                    services,
                    orphanServices);
        }));
    }

    @Operation(summary = "创建账号 (hostId 必填; labelIds 可选 query param 打标签)")
    @PostMapping
    @RequiresPermission("account:edit")
    public Result<AccountDetailVO> create(@RequestParam String hostId,
                                           @RequestBody @Valid HostAccountCreateRequest req,
                                           @RequestParam(required = false) List<String> labelIds) {
        return Result.ok(toVO(accountService.create(hostId, toEntity(req), labelIds)));
    }

    @Operation(summary = "快速创建账号 (按 ip 自动 upsert host, 无需 hostId)")
    @PostMapping("/quick")
    @RequiresPermission("account:edit")
    public Result<AccountDetailVO> quickCreate(@RequestBody @Valid QuickAccountCreateRequest req) {
        return Result.ok(toVO(accountService.quickCreate(req)));
    }

    @Operation(summary = "账号详情 (全局 id, 不需 hostId)")
    @GetMapping("/{id}")
    public Result<AccountDetailVO> get(@PathVariable String id) {
        return Result.ok(toVO(accountService.getById(id)));
    }

    @Operation(summary = "更新账号 (labelIds 为 null 不动, 空数组清空标签)")
    @PutMapping("/{id}")
    @RequiresPermission("account:edit")
    public Result<AccountDetailVO> update(@PathVariable String id,
                                          @RequestBody @Valid HostAccountUpdateRequest req,
                                          @RequestParam(required = false) List<String> labelIds) {
        return Result.ok(toVO(accountService.update(id, toEntity(req), labelIds)));
    }

    @Operation(summary = "删除账号")
    @DeleteMapping("/{id}")
    @RequiresPermission("account:edit")
    public Result<Void> delete(@PathVariable String id) {
        accountService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "重置账号密码")
    @PutMapping("/{id}/password")
    @RequiresPermission("account:edit")
    public Result<Void> updatePassword(@PathVariable String id,
                                        @RequestBody @Valid AccountPasswordRequest req) {
        accountService.updatePassword(id, req.newPassword());
        return Result.ok();
    }

    /**
     * 查询账号的明文密码 (按 id).
     * <p>
     * 高敏接口: 返回 AES 解密后的明文密码, 仅供运维排障 / SSH 接管场景使用.
     * <p>
     * 已加 {@code @RequiresPermission("account:password:view")} 收紧 (种子挂 POWER_USER), 操作日志将被记录.
     *
     * @param id 账号 id
     */
    @Operation(summary = "查询账号明文密码 (按 id)")
    @GetMapping("/{id}/plain-password")
    @RequiresPermission("account:password:view")
    public Result<PlainPasswordVO> getPlainPasswordById(@PathVariable String id) {
        HostAccount account = accountService.getById(id);  // 找不到抛 HOST_ACCOUNT_NOT_FOUND
        String plain = credentialService.decrypt(account.getPassword());
        if (plain == null) {
            throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED);
        }
        return Result.ok(new PlainPasswordVO(account.getId(), account.getUsername(), plain));
    }

    /**
     * 查询账号的明文密码 (按 ip; 可选 username).
     * <p>
     * <strong>统一数组响应</strong>: 无论是否传 {@code username}, data 始终为 {@link PlainPasswordListVO},
     * 内部 {@code accounts} 是 list; 传了 username 返回单元素数组, 不传返回该 IP 下全部账号.
     * <p>
     * <strong>"无数据"业务语义</strong>靠 {@link MatchStatus} 区分:
     * <ul>
     *   <li>{@code OK} — 找到账号 ({@code count >= 1})</li>
     *   <li>{@code USERNAME_NOT_FOUND} — 传了 username 但账号不存在 (前端展示"该账号不存在")</li>
     *   <li>{@code IP_HAS_NO_ACCOUNTS} — 没传 username 但 IP 下无账号 (前端展示"该 IP 下没有任何账号")</li>
     * </ul>
     * 注: 接口 1 (按 id) 找不到账号仍抛 {@code HOST_ACCOUNT_NOT_FOUND}, 走异常分支; 这里"范围查询无结果"是业务"无数据".
     * <p>
     * 高敏接口: 返回 AES 解密后的明文密码, 仅供运维排障 / SSH 接管场景使用.
     * <p>
     * 批量场景 ({@code username} 缺省) 下, 单条密文损坏仅令该条 {@code password=null}, 不阻塞整批;
     * 单条场景 ({@code username} 提供) 下解不开按 {@code PASSWORD_DECRYPT_FAILED} 失败 (系统级错误, 不归 {@code status}).
     *
     * @param ip       主机 IP (必填)
     * @param username SSH 用户名 (可选, 缺省 = 该 IP 下全部账号)
     */
    @Operation(summary = "查询账号明文密码 (按 ip; 可选 username)")
    @GetMapping("/plain-password")
    @RequiresPermission("account:password:view")
    public Result<PlainPasswordListVO> getPlainPasswordByIp(
            @RequestParam String ip,
            @RequestParam(required = false) String username) {
        if (username != null && !username.isBlank()) {
            // 提供 username: 用 findAccount 不抛异常; 找不到用 status=USERNAME_NOT_FOUND 表达
            HostAccount account = credentialService.findAccount(ip, username);
            if (account == null) {
                return Result.ok(new PlainPasswordListVO(
                        ip, username, MatchStatus.USERNAME_NOT_FOUND, 0, List.of()));
            }
            String plain = credentialService.decrypt(account.getPassword());
            if (plain == null) {
                throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED);
            }
            return Result.ok(new PlainPasswordListVO(
                    ip, username, MatchStatus.OK, 1,
                    List.of(new PlainPasswordVO(account.getId(), account.getUsername(), plain))));
        }
        // 不传 username: 查该 IP 下全部; 空集合用 status=IP_HAS_NO_ACCOUNTS 表达
        List<HostAccount> all = accountService.listByIp(ip);
        List<PlainPasswordVO> accounts = all.stream()
                .map(a -> new PlainPasswordVO(
                        a.getId(),
                        a.getUsername(),
                        credentialService.decrypt(a.getPassword())))  // 密文损坏时容错: password=null
                .toList();
        MatchStatus status = accounts.isEmpty() ? MatchStatus.IP_HAS_NO_ACCOUNTS : MatchStatus.OK;
        return Result.ok(new PlainPasswordListVO(ip, null, status, accounts.size(), accounts));
    }

    /**
     * 账号 SSH 检测当前快照统计 (实时, 无时间窗口).
     * <p>
     * 数据源 {@code host_account.last_check_result} / {@code last_check_category},
     * 返回纳管账号总数 + 最近一次校验成功/失败分布 + 失败 7 分类拆分.
     * <p>
     * 应用场景:
     * <ul>
     *   <li>HomeView 工作台 → hostId 缺省, 全平台快照</li>
     *   <li>HostDetailView 账号 Tab → hostId 限定单 host</li>
     * </ul>
     *
     * @param hostId 限定 host (可选, 缺省 = 全平台)
     */
    @Operation(summary = "账号 SSH 检测当前快照 (hostId 可选)")
    @GetMapping("/check-stats")
    public Result<CheckStatsVO> checkStats(
            @RequestParam(required = false) String hostId) {
        return Result.ok(accountService.getCheckStats(hostId));
    }

    // ============== DTO 转换 ==============

    /** 单查场景: 每个账号单独取 labelIds (get / create / update / quickCreate 用); host 缺失保持抛 HOST_NOT_FOUND 的既有语义 */
    private AccountDetailVO toVO(HostAccount account) {
        return toVO(account, hostService.getByIp(account.getIp()), accountService.mapLabelIds(List.of(account.getId())),
                historyService.latestExpireQueryByAccountIds(List.of(account.getId())).get(account.getId()));
    }

    /**
     * 分页场景: labelIds 与 host 各一次批量 IN 查询, 再逐行组装 (避免 N+1).
     * <p>
     * host 批量走 {@code account.hostId} (create / quickCreate / import 路径均强制 hostId 与 host.ip 一致, 比 ip 更准
     * 且 {@code host.uk_ip} 逐行点查在 size=500 时是 500 次串行往返, 曾经是 {@code /accounts} 慢 6-7 倍的主因);
     * host 缺失 (孤儿账号) 时 JOIN 字段传 null, 不再像 {@code getByIp} 那样抛 HOST_NOT_FOUND 拖垮整页.
     */
    private PageResult<AccountDetailVO> toPageVO(PageResult<HostAccount> page) {
        List<HostAccount> records = page.records() == null ? List.of() : page.records();
        List<String> ids = records.stream().map(HostAccount::getId).toList();
        List<String> hostIds = records.stream()
                .map(HostAccount::getHostId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<String, Host> hostMap = hostService.listByIds(hostIds).stream()
                .collect(Collectors.toMap(Host::getId, h -> h));
        Map<String, List<String>> labelMap = accountService.mapLabelIds(ids);
        // 最近一条 EXPIRE_QUERY 历史: result=FAILED → 当前行上的 password_expire_time 是上次成功查询的旧值
        // (临期页「查询失败」/ 实测层 tag 的数据源). /accounts 与 /accounts/expiring 共用同一填充, 口径一致.
        Map<String, HostAccountCheckLog> latestExpireQuery = historyService.latestExpireQueryByAccountIds(ids);
        return page.map(a -> toVO(a, hostMap.get(a.getHostId()), labelMap,
                latestExpireQuery.get(a.getId())));
    }

    /** 活跃引用: businessState ∈ {ACTIVE, READY} (SPEC §3.2) */
    private static int countActiveServices(List<ServiceBriefVO> services) {
        if (services == null) return 0;
        return (int) services.stream()
                .filter(s -> s.businessState() == ProcessBusinessState.ACTIVE
                        || s.businessState() == ProcessBusinessState.READY)
                .count();
    }

    private AccountDetailVO toVO(HostAccount account, Host host, Map<String, List<String>> labelMap,
                                 HostAccountCheckLog latestExpireQuery) {
        return new AccountDetailVO(
                account.getId(),
                account.getHostId(),
                account.getIp(),
                host != null ? host.getHostname() : null,
                host != null ? host.getOsType() : null,
                host != null ? host.getStatus() : null,
                account.getUsername(),
                account.getAccountType(),
                account.getPasswordExpireTime(),
                account.getPasswordExpirePending(),
                account.getLastCheckTime(),
                account.getLastCheckResult(),
                account.getLastCheckCategory(),  // 透传最近一次失败分类
                // 最近一次过期查询三态: FAILED=true (值已过时) / SUCCESS=false / 无历史=null (从未查询)
                latestExpireQuery == null ? null
                        : latestExpireQuery.getResult() == CheckResult.FAILED,
                latestExpireQuery != null ? latestExpireQuery.getCheckTime() : null,
                labelMap.getOrDefault(account.getId(), List.of()),
                account.getCreateTime(),
                account.getUpdateTime()
        );
    }

    /** Request → Entity (白名单, 不会污染 hostId/ip/lastCheck 等字段) */
    private static HostAccount toEntity(HostAccountCreateRequest req) {
        HostAccount account = new HostAccount();
        account.setUsername(req.username());
        account.setPassword(req.password());
        account.setAccountType(req.accountType());
        return account;
    }

    private static HostAccount toEntity(HostAccountUpdateRequest req) {
        HostAccount account = new HostAccount();
        account.setPassword(req.password());
        account.setAccountType(req.accountType());
        account.setPasswordExpireTime(req.passwordExpireTime());
        account.setPasswordExpirePending(req.passwordExpirePending());
        return account;
    }
}
