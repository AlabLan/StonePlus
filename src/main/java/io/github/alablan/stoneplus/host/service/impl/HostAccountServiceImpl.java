package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.account.CheckStatsVO;
import io.github.alablan.stoneplus.host.dto.account.QuickAccountCreateRequest;
import io.github.alablan.stoneplus.host.dto.account.ServiceBriefVO;
import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.host.service.OpOrchestrationHelper;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.common.net.InetAddresses;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 主机账号服务实现.
 * <p>
 * 账号变更提交后由 {@link OpOrchestrationHelper} 直接编排相关的异步运维任务;
 * 账号过期时间和检测结果分别由对应操作的结果处理器回写.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class HostAccountServiceImpl extends ServiceImpl<HostAccountMapper, HostAccount>
        implements IHostAccountService {

    private final HostMapper hostMapper;
    private final HostCredentialService credentialService;
    private final IHostService hostService;
    private final OpOrchestrationHelper opOrchestration;
    private final IProcessManagedService processManagedService;
    private final ProcessManagedMapper processManagedMapper;
    private final ISystemdService systemdService;
    private final HostAccountCheckLogMapper checkLogMapper;
    private final AccountLabelRelationMapper labelRelationMapper;
    /**
     * 密码变更审计 (SPEC_CHANGE_PASSWORD §2.5 D18): 库内存储密码编辑此前零记录,
     * 由 {@link #updatePassword} 同事务补一行 PLATFORM_STORED 日志.
     */
    private final IChangePasswordLogService changePasswordLogService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostAccount create(String hostId, HostAccount account, List<String> labelIds) {
        Host host = hostMapper.selectById(hostId);
        if (host == null) throw new BusinessException(ResultCode.HOST_NOT_FOUND);

        // ip 由 host 决定, 业务层强制填, 不接受外部覆盖
        account.setHostId(hostId);
        account.setIp(host.getIp());

        // 唯一性: (ip, username) - DB 唯一键兜底
        if (baseMapper.selectByIpAndUsername(host.getIp(), account.getUsername()) != null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_DUPLICATE);
        }

        // 加密密码.
        // 注意: 不要写成 `if (password != null && !password.isBlank()) 加密` —— 短路分支会让
        // 空白密码保持原值(明文)落库, 是"漏了就存明文"的形态. 空白密码统一交给 encrypt 拒绝.
        if (account.getPassword() != null) {
            account.setPassword(credentialService.encrypt(account.getPassword()));
        }
        // account_type 必填
        if (account.getAccountType() == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_TYPE_REQUIRED);
        }

        // 新账号的过期时间尚未确认, 显式标记待 getExpireTime 回写.
        // 不能依赖 DDL 默认值 0: 「expire_time IS NULL && pending=false」的语义是「已确认永不过期」
        // (见 isNeverExpire), 若建号时就落 0, 则 getExpireTime 未跑完/失败期间该账号会被静默
        // 伪装成永不过期, 且没有重试抓手 —— 与批量导入 (AccountImportServiceImpl)、改密
        // (updatePassword)、延期 (ResetExpiryResultHandler) 三条路径对齐, 它们均显式置 true.
        account.setPasswordExpirePending(true);

        save(account);
        // 创建时全量打标签 (null/空 = 不打)
        if (labelIds != null && !labelIds.isEmpty()) {
            assignLabels(account.getId(), labelIds);
        }

        // 创建后编排 SSH 检测、过期时间查询等异步任务
        opOrchestration.afterAccountChange(account.getId(), hostId, host.getStatus(), false);

        return account;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostAccount quickCreate(QuickAccountCreateRequest req) {
        // 1. ip 合法性 (Guava InetAddresses 严格校验, 拒绝 999.0.0.1 等非 IPv4/IPv6 字面量)
        if (!InetAddresses.isInetAddress(req.ip())) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "ip 非法: " + req.ip());
        }

        // 2. 按 ip upsert host (复用 IHostService.upsertByIp)
        IHostService.UpsertResult upsert = hostService.upsertByIp(req.ip(), CreatedSource.IMPORT);
        Host host = upsert.host();

        // 3. 复用现有 create(hostId, entity) - 唯一性校验 + 加密 + save + 标签 + 编排
        HostAccount account = new HostAccount();
        account.setUsername(req.username());
        account.setPassword(req.password());
        account.setAccountType(req.accountType());
        return this.create(host.getId(), account, req.labelIds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostAccount update(String hostId, String accountId, HostAccount account, List<String> labelIds) {
        HostAccount existing = getById(hostId, accountId);
        applyPatch(existing, account);
        updateById(existing);
        replaceLabels(accountId, labelIds);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String hostId, String accountId) {
        getById(hostId, accountId);  // 校验存在
        // 业务层级联 (无 FK, 由事务保证一致性): 先清账号标签关联 + 纳管关联, 再删账号
        labelRelationMapper.deleteByAccountId(accountId);
        processManagedService.deleteByAccountId(accountId);
        systemdService.deleteByAccountId(accountId);
        removeById(accountId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String accountId) {
        getById(accountId);  // 校验存在
        // 业务层级联 (无 FK, 由事务保证一致性): 先清账号标签关联 + 纳管关联, 再删账号
        labelRelationMapper.deleteByAccountId(accountId);
        processManagedService.deleteByAccountId(accountId);
        systemdService.deleteByAccountId(accountId);
        removeById(accountId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HostAccount update(String accountId, HostAccount account, List<String> labelIds) {
        HostAccount existing = getById(accountId);
        applyPatch(existing, account);
        updateById(existing);
        replaceLabels(accountId, labelIds);
        return existing;
    }

    @Override
    public PageResult<HostAccount> page(PageQuery query, String hostId, String ip,
                                          AccountType accountType, String keyword, CheckResult lastCheckResult,
                                          FailureCategory lastCheckCategory,
                                          List<String> labelIds, LabelMatchMode labelMatch) {
        LambdaQueryWrapper<HostAccount> wrapper = new LambdaQueryWrapper<>();
        if (hostId != null) wrapper.eq(HostAccount::getHostId, hostId);
        if (ip != null && !ip.isBlank()) wrapper.eq(HostAccount::getIp, ip);
        if (accountType != null) wrapper.eq(HostAccount::getAccountType, accountType);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like(HostAccount::getIp, keyword)
                    .or().like(HostAccount::getUsername, keyword));
        }
        if (lastCheckResult != null) {
            // 过滤最近一次 SSH 校验结果 (host_account.last_check_result):
            //   UNCHECKED → 走 IS NULL 路径 (DB 列 NULL 才是真"未校验"语义)
            //   SUCCESS/FAILED → 走精确匹配 (枚举自带 .name() = 字符串)
            if (lastCheckResult == CheckResult.UNCHECKED) {
                wrapper.isNull(HostAccount::getLastCheckResult);
            } else {
                wrapper.eq(HostAccount::getLastCheckResult, lastCheckResult);
            }
        }
        if (lastCheckCategory != null) {
            // 失败分类细分 (仅 FAILED 行有 category 值, 隐含"失败 + 该分类"语义, 与 lastCheckResult 独立 AND)
            wrapper.eq(HostAccount::getLastCheckCategory, lastCheckCategory);
        }
        if (labelIds != null && !labelIds.isEmpty()) {
            // 标签筛选: 每标签一次关联表点查 (走 idx_label_id) → 取 account_id 集合再 in;
            // labelMatch: ANY = 并集 (历史 OR 语义, 默认) / ALL = 交集 (任一标签空集即短路空页);
            // 含不存在标签 → 空集 (宽容空页, 不抛异常)
            LabelMatchMode mode = labelMatch == null ? LabelMatchMode.ANY : labelMatch;
            Set<String> matched = null;
            for (String labelId : labelIds) {
                Set<String> ids = new HashSet<>(labelRelationMapper.selectAccountIdsByLabelId(labelId));
                if (matched == null) {
                    matched = ids;
                } else if (mode == LabelMatchMode.ALL) {
                    matched.retainAll(ids);
                } else {
                    matched.addAll(ids);
                }
                if (mode == LabelMatchMode.ALL && matched.isEmpty()) {
                    return PageResult.empty();
                }
            }
            if (matched == null || matched.isEmpty()) {
                return PageResult.empty();
            }
            wrapper.in(HostAccount::getId, matched);
        }
        wrapper.orderByDesc(HostAccount::getUpdateTime);
        Page<HostAccount> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }

    @Override
    public PageResult<HostAccount> pageExpiring(PageQuery query, int days) {
        if (days < 1 || days > 365) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "days 必须在 1-365 之间");
        }
        Instant deadline = Instant.now().plus(Duration.ofDays(days));
        LambdaQueryWrapper<HostAccount> wrapper = new LambdaQueryWrapper<HostAccount>()
                .isNotNull(HostAccount::getPasswordExpireTime)
                .le(HostAccount::getPasswordExpireTime, deadline)
                .orderByAsc(HostAccount::getPasswordExpireTime);
        Page<HostAccount> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }

    @Override
    public PageResult<HostAccount> pageServiceReferenced(PageQuery query, boolean onlyRisk) {
        List<String> referencedIds = processManagedMapper.selectReferencedAccountIds();
        if (referencedIds.isEmpty()) {
            return PageResult.empty();
        }
        // 不 JOIN host.status: 被服务引用即需关注, 主机被标 DISABLED 不代表账号密码无关紧要 (D3)
        LambdaQueryWrapper<HostAccount> wrapper = new LambdaQueryWrapper<HostAccount>()
                .in(HostAccount::getId, referencedIds);
        if (onlyRisk) {
            // 与前端风险等级 1-5 同口径 (SPEC §4.3): 未校验 / SSH 校验失败 / 密码快过期或已过期。
            // 过滤掉等级 6「正常」= 最近校验 SUCCESS 且无 7 天内过期信号。
            Instant deadline = Instant.now().plus(Duration.ofDays(7));
            wrapper.and(w -> w.isNull(HostAccount::getLastCheckResult)
                    .or().eq(HostAccount::getLastCheckResult, CheckResult.FAILED)
                    .or(inner -> inner.isNotNull(HostAccount::getPasswordExpireTime)
                            .le(HostAccount::getPasswordExpireTime, deadline)));
        }
        wrapper.orderByDesc(HostAccount::getUpdateTime);
        return PageResult.of(page(query.toMybatisPage(), wrapper));
    }

    @Override
    public List<HostAccount> listServiceReferenced() {
        List<String> referencedIds = processManagedMapper.selectReferencedAccountIds();
        if (referencedIds.isEmpty()) {
            return Collections.emptyList();
        }
        // 关键: 直接 listByIds, 绝不经过 listAllCheckable —— 后者 wrapper 强制排除 host.status=DISABLED,
        // 与本模式「动态范围不排除 DISABLED 主机下的账号」的有意差异冲突 (D3 回归锁)。
        // 取不到的孤儿 id 由 selectBatchIds 静默忽略 (宽容语义, 同 SPECIFY)。
        return listByIds(referencedIds);
    }

    @Override
    public Map<String, List<ServiceBriefVO>> mapServiceBriefsByAccountIds(List<String> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) return Map.of();
        List<ProcessManaged> processes = processManagedMapper.selectByAccountIds(accountIds);
        if (processes.isEmpty()) return Map.of();
        // 两次轻量 IN 映射 (username / hostIp), 全程无 N+1; 口径对齐 ProcessManagedVO fail-soft
        Map<String, String> usernameMap = mapUsernamesByIds(
                processes.stream().map(ProcessManaged::getAccountId)
                        .filter(Objects::nonNull).distinct().toList());
        Map<String, String> hostIpMap = hostService.mapIpsByIds(
                processes.stream().map(ProcessManaged::getHostId)
                        .filter(Objects::nonNull).distinct().toList());
        Map<String, List<ServiceBriefVO>> grouped = new HashMap<>();
        for (ProcessManaged p : processes) {
            String username = usernameMap.get(p.getAccountId());
            grouped.computeIfAbsent(p.getAccountId(), k -> new ArrayList<>()).add(
                    new ServiceBriefVO(
                            p.getId(), p.getName(), p.getBusinessState(),
                            hostIpMap.get(p.getHostId()), username, username == null));
        }
        grouped.replaceAll((k, v) -> List.copyOf(v.stream().sorted(SERVICE_BRIEF_ORDER).toList()));
        return Map.copyOf(grouped);
    }

    @Override
    public List<ServiceBriefVO> listOrphanReferencedServices() {
        List<ProcessManaged> orphans = processManagedMapper.selectOrphanReferencedServices();
        if (orphans.isEmpty()) return List.of();
        Map<String, String> hostIpMap = hostService.mapIpsByIds(
                orphans.stream().map(ProcessManaged::getHostId)
                        .filter(Objects::nonNull).distinct().toList());
        // 账号已删 → username 恒 null / accountDeleted 恒 true (SPEC §3.5)
        return List.copyOf(orphans.stream()
                .map(p -> new ServiceBriefVO(
                        p.getId(), p.getName(), p.getBusinessState(),
                        hostIpMap.get(p.getHostId()), null, true))
                .sorted(SERVICE_BRIEF_ORDER)
                .toList());
    }

    /** 服务列表排序: 活跃 (ACTIVE / READY) 优先, 同级按服务名 (SPEC §3.2 / D5) */
    private static final Comparator<ServiceBriefVO> SERVICE_BRIEF_ORDER =
            Comparator.comparingInt((ServiceBriefVO s) -> serviceRank(s.businessState()))
                    .thenComparing(ServiceBriefVO::name, Comparator.nullsLast(String::compareTo));

    private static int serviceRank(ProcessBusinessState state) {
        if (state == ProcessBusinessState.ACTIVE) return 0;
        if (state == ProcessBusinessState.READY) return 1;
        return 2;
    }

    @Override
    public void deleteByIpAndUsername(String ip, String username) {
        HostAccount account = baseMapper.selectByIpAndUsername(ip, username);
        if (account != null) removeById(account.getId());
    }

    @Override
    public HostAccount getById(String hostId, String accountId) {
        HostAccount account = getOne(new LambdaQueryWrapper<HostAccount>()
                .eq(HostAccount::getId, accountId)
                .eq(HostAccount::getHostId, hostId));
        if (account == null) throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        return account;
    }

    @Override
    public HostAccount getById(String accountId) {
        HostAccount account = super.getById(accountId);
        if (account == null) throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        return account;
    }

    @Override
    public List<HostAccount> listByIds(List<String> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) return Collections.emptyList();
        return baseMapper.selectBatchIds(accountIds);
    }

    @Override
    public HostAccount getByIpAndUsername(String ip, String username) {
        HostAccount account = baseMapper.selectByIpAndUsername(ip, username);
        if (account == null) throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        return account;
    }

    @Override
    public List<HostAccount> listByHostId(String hostId) {
        return baseMapper.selectByHostId(hostId);
    }

    @Override
    public List<HostAccount> listByIp(String ip) {
        if (ip == null || ip.isBlank()) return Collections.emptyList();
        return lambdaQuery().eq(HostAccount::getIp, ip).list();
    }

    @Override
    public List<HostAccount> listAllEnabled() {
        // join host 表, host.status IN (UNVERIFIED, VERIFIED) 才返回 (排除 DISABLED/FAILED)
        return baseMapper.selectEnabledAccounts();
    }

    @Override
    public List<HostAccount> listAllCheckable() {
        // join host 表, host.status IN (UNVERIFIED, VERIFIED, FAILED) 才返回 (仅排除 DISABLED)
        return baseMapper.selectCheckableAccounts();
    }

    @Override
    public List<HostAccount> listAllCheckable(HostStatus hostStatusFilter) {
        if (hostStatusFilter == null) {
            return listAllCheckable();
        }
        // 内存过滤: 全集先由 mapper 查, 再按 hostStatusFilter 二次过滤, 避免为筛选单独加一组 SQL
        HostStatus target = hostStatusFilter;
        return listAllCheckable().stream()
                .filter(a -> {
                    Host host = hostService.getByIp(a.getIp());
                    return host != null && host.getStatus() == target;
                })
                .toList();
    }

    @Override
    public List<HostAccount> listByHostIdsAndUsername(List<String> hostIds, String username) {
        if (hostIds == null || hostIds.isEmpty()) return Collections.emptyList();
        return baseMapper.selectByHostIdsAndUsername(hostIds, username);
    }

    @Override
    public List<HostAccount> listByHostIdsAndType(List<String> hostIds, AccountType type) {
        if (hostIds == null || hostIds.isEmpty() || type == null) return Collections.emptyList();
        return baseMapper.selectByHostIdsAndType(hostIds, type);
    }

    @Override
    public List<HostAccount> listOperators(String ip, String targetUsername) {
        // 取该 IP 下所有账号
        Host host = hostMapper.selectByIp(ip);
        if (host == null) return Collections.emptyList();
        List<HostAccount> accounts = baseMapper.selectByHostId(host.getId());

        // 过滤 + 排序
        return accounts.stream()
                .filter(a -> a.getAccountType().canOperateOn(targetUsername, a.getUsername()))
                .sorted(Comparator.comparingInt(
                        (HostAccount a) -> a.getAccountType().getPrivilege()).reversed())
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePassword(String accountId, String newPlainPassword) {
        // 先读一次: ① 老密文快照 (审计用, 换掉就再也拿不回来) ② 账号不存在时早失败, 不产生半截写入
        HostAccount before = getById(accountId);
        String oldCipher = before.getPassword();

        String encrypted = credentialService.encrypt(newPlainPassword);
        Instant now = Instant.now();
        baseMapper.updatePassword(accountId, encrypted, now);

        // 改密后重置 expire 待查询标记, 触发过期时间重查任务
        baseMapper.setExpirePending(accountId, true, now);
        Host host = hostService.getByIp(before.getIp());

        // 审计旁路 (SPEC §2.5 D18): 库内存储密码编辑此前是整个平台唯一的密码变更黑洞.
        // 刻意<b>同事务且不吞异常</b>: 改密是高风险动作, "改了但没记录"比"没改成"更糟 ——
        // 于是宁可一起回滚 (用户看到报错, 重试即可), 也不留一条无据可查的密码变更.
        changePasswordLogService.recordPlatformStored(
                accountId,
                before.getIp(),
                host != null ? host.getSshPort() : null,
                before.getUsername(),
                OperatorUtils.currentUsername(),
                oldCipher,
                encrypted);

        opOrchestration.afterAccountChange(
                accountId, host.getId(), host.getStatus(), true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyHostChangePasswordSuccess(String accountId, String newPasswordCipher,
                                              Instant afterExpireTime, boolean afterNeverExpire,
                                              boolean expireVerified) {
        HostAccount existing = getById(accountId);   // 不存在抛 HOST_ACCOUNT_NOT_FOUND
        Instant now = Instant.now();

        // last_check_* 清空 = 回到"待验证" (chpasswd 写 shadow 成功 ≠ 登录验证通过,
        // nologin/禁密码认证的账号 shadow 照样被改; 由 checkSsh 用已同步的新密码闭环).
        // 失败/矛盾态不会走到本方法, 状态保持不变.
        // 过期时间三态 (成对写, 绝不落 "NULL + pending=false" 这个"已确认永不过期"组合):
        //   回查成功 -> 写回查值 (never = NULL) + 清 pending
        //   回查失败 -> 时间原样回填 + 置 pending (等下一次 getExpireTime 重查)
        Instant expireTime = expireVerified
                ? (afterNeverExpire ? null : afterExpireTime)
                : existing.getPasswordExpireTime();
        boolean pending = !expireVerified;

        baseMapper.applyChangePasswordSuccess(
                accountId,
                newPasswordCipher,
                expireTime,
                pending,
                now);
    }

    @Override
    public void updatePasswordExpireTime(String accountId, Instant expireTime) {
        baseMapper.updatePasswordExpireTime(accountId, expireTime, Instant.now());
    }

    @Override
    public void clearExpirePending(String accountId) {
        baseMapper.clearExpirePending(accountId, Instant.now());
    }

    @Override
    public void setExpirePending(String accountId, boolean pending) {
        baseMapper.setExpirePending(accountId, pending, Instant.now());
    }

    @Override
    public Instant getPasswordExpireTimeSnapshot(String accountId) {
        return getById(accountId).getPasswordExpireTime();
    }

    @Override
    public boolean isNeverExpire(String accountId) {
        HostAccount account = getById(accountId);
        return account.getPasswordExpireTime() == null
                && !Boolean.TRUE.equals(account.getPasswordExpirePending());
    }

    @Override
    public void recordCheckResult(String accountId, boolean success, FailureCategory category) {
        // 成功时强制把 category 置 null (语义: 无失败 = 无分类), 避免脏写
        FailureCategory cat = success ? null : category;
        Instant now = Instant.now();
        baseMapper.updateCheckResult(
                accountId,
                now,
                success ? CheckResult.SUCCESS : CheckResult.FAILED,
                cat,
                now);
    }

    @Override
    public List<HostAccount> listSimple(String hostId) {
        // 引用数据通道专用 (前身 /accounts/dict 的 listDict, SPEC_OPTION_CHANNEL 收通道后改造保留):
        // .select 投影只取 5 列 (id/username/ip/accountType/hostId), 不查 password / lastCheck 等重列;
        // hostId 过滤走索引 idx_host_id; 按 ip + username 排序保证下拉稳定
        LambdaQueryWrapper<HostAccount> wrapper = new LambdaQueryWrapper<HostAccount>()
                .select(HostAccount::getId, HostAccount::getUsername, HostAccount::getIp,
                        HostAccount::getAccountType, HostAccount::getHostId)
                .orderByAsc(HostAccount::getIp)
                .orderByAsc(HostAccount::getUsername);
        if (hostId != null && !hostId.isBlank()) {
            wrapper.eq(HostAccount::getHostId, hostId);
        }
        return list(wrapper);
    }

    @Override
    public Map<String, List<String>> mapLabelIds(List<String> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) return Map.of();
        // 批量查询避免 N+1: 一次 IN 查询 + 内存分组 (account_id -> label_id 列表)
        Map<String, List<String>> result = new HashMap<>();
        for (AccountLabelRelation r : labelRelationMapper.selectByAccountIds(accountIds)) {
            result.computeIfAbsent(r.getAccountId(), k -> new ArrayList<>()).add(r.getLabelId());
        }
        return result;
    }

    @Override
    public Map<String, String> mapUsernamesByIds(List<String> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) return Map.of();
        // 轻量投影 (id+username, 不拖 password 等重列) + 一次 IN; 已删账号不在结果里 = 调用方 fail-soft
        return list(new LambdaQueryWrapper<HostAccount>()
                .select(HostAccount::getId, HostAccount::getUsername)
                .in(HostAccount::getId, accountIds)).stream()
                .collect(Collectors.toMap(HostAccount::getId, HostAccount::getUsername));
    }

    @Override
    public List<String> listAccountIdsByLabelIds(List<String> labelIds) {
        if (labelIds == null || labelIds.isEmpty()) return Collections.emptyList();
        return labelIds.stream()
                .flatMap(labelId -> labelRelationMapper.selectAccountIdsByLabelId(labelId).stream())
                .distinct()
                .toList();
    }

    @Override
    public CheckStatsVO getCheckStats(String hostId) {
        // 聚合查询: 单行 Map (alias 见 HostAccountCheckLogMapper.aggregateCheckStats)
        Map<String, Object> row = checkLogMapper.aggregateCheckStats(hostId);

        // null-safe: SUM 在 0 行匹配时返回 NULL (而不是 0), 需要显式兜底为 0L
        return new CheckStatsVO(
                asLong(row, "total_count"),
                asLong(row, "success_count"),
                asLong(row, "failed_count"),
                asLong(row, "auth_fail_count"),
                asLong(row, "network_error_count"),
                asLong(row, "too_many_auth_failures_count"),
                asLong(row, "password_expired_count"),
                asLong(row, "connect_timeout_count"),
                asLong(row, "command_timeout_count"),
                asLong(row, "unknown_count"));
    }

    // ============== 标签关联维护 (镜像 HostServiceImpl.assignLabels) ==============

    /**
     * 全量替换式打标签: 先清空该账号全部关联, 再按 labelIds 重建.
     * <p>
     * labelIds 为 null 不动 (调用方未表达标签意图), 空数组 = 清空.
     * 只能被 @Transactional 方法调用 (update 两版本), 保证一致性.
     */
    private void replaceLabels(String accountId, List<String> labelIds) {
        if (labelIds == null) return;
        labelRelationMapper.deleteByAccountId(accountId);
        if (!labelIds.isEmpty()) {
            assignLabels(accountId, labelIds);
        }
    }

    /** 批量插入关联 (不去校验 label 存在 — 与主机侧一致, 宽容语义) */
    private void assignLabels(String accountId, List<String> labelIds) {
        Instant now = Instant.now();
        List<AccountLabelRelation> list = labelIds.stream()
                .distinct()
                .map(lid -> {
                    AccountLabelRelation r = new AccountLabelRelation();
                    r.setAccountId(accountId);
                    r.setLabelId(lid);
                    r.setCreateTime(now);
                    return r;
                })
                .toList();
        labelRelationMapper.batchInsert(list);
    }

    /**
     * 将 patch 中的非 null 字段应用到 existing 实体 (username 唯一性校验 + password 三态 + expireTime).
     * <p>
     * 两个公开 update 方法共用此逻辑, 消除重复并保证行为一致.
     */
    private void applyPatch(HostAccount existing, HostAccount patch) {
        // username 改了要校验唯一性
        if (patch.getUsername() != null && !patch.getUsername().equals(existing.getUsername())) {
            if (baseMapper.selectByIpAndUsername(existing.getIp(), patch.getUsername()) != null) {
                throw new BusinessException(ResultCode.HOST_ACCOUNT_DUPLICATE);
            }
            existing.setUsername(patch.getUsername());
        }
        // account_type 可改
        if (patch.getAccountType() != null) {
            existing.setAccountType(patch.getAccountType());
        }
        // password: null = 不改; 非 null 一律走 encrypt (密码为空/纯空白由 encrypt 统一拒绝).
        // 已取消旧行为「纯空白 = 清空密码」—— 该语义意外可达 (短空白被 @Size 拦下, 只有
        // ≥8 个空白才落到这里), 同一件事两种结果; 需要清空应走删除账号, 而不是输入空格.
        if (patch.getPassword() != null) {
            existing.setPassword(credentialService.encrypt(patch.getPassword()));
        }
        // password_expire_time 可改; 显式设置时间 = 已确认, 清 pending 标记
        if (patch.getPasswordExpireTime() != null) {
            existing.setPasswordExpireTime(patch.getPasswordExpireTime());
            existing.setPasswordExpirePending(false);
        }
    }

    /**
     * 从聚合 Map 读 long 值. SUM/COUNT 在 0 行匹配时返回 NULL (而非 0), Jackson/MyBatis 反序列化
     * 后是 Java {@code null}. 这里显式兜底 0L 保证前端拿到的是有效数字, 避免 NPE.
     */
    private static long asLong(Map<String, Object> row, String key) {
        Object v = row == null ? null : row.get(key);
        if (v == null) return 0L;
        return ((Number) v).longValue();
    }
}