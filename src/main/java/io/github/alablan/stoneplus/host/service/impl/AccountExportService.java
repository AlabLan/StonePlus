package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.host.entity.AccountExportScope;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 账号导出的行装配服务 (读侧, 不触碰任何 SSH op / Pipeline) — 三种范围共用本装配:
 * <ul>
 *     <li>{@link AccountExportScope#FAILED} — 最近一次 SSH 校验失败账号 (旧密码回灌用)</li>
 *     <li>{@link AccountExportScope#SUCCESS} — 最近一次 SSH 校验成功账号</li>
 *     <li>{@link AccountExportScope#ALL} — 全部账号 (含未校验)</li>
 * </ul>
 * 装配一次跑完 4 类批量查询, 全程无 N+1:
 * <ol>
 *     <li>账号清单 — 按 scope 走 {@link HostAccountMapper} 的
 *         {@code selectFailedAccounts} / {@code selectSuccessAccounts} / {@code selectAllAccounts}</li>
 *     <li>主机名 — 按 hostId 批量 {@link IHostService#listByIds} (与
 *         {@code AccountController.toPageVO} 同模式; 孤儿账号 hostname 置空不拖垮导出)</li>
 *     <li>标签名 — 关联表批量 + 标签全量 {@link IAccountLabelService#list} 建 id→name 映射</li>
 *     <li>失败原因 — 最近一条 LOGIN_CHECK 历史批量反查
 *         {@link HostAccountCheckLogMapper#selectLatestLoginCheckMessages}
 *         (仅 FAILED 行取用; 成功账号的最近 message 是"登录成功"类文案, 填进"失败原因"列语义错位)</li>
 * </ol>
 * 密码逐行 {@link HostCredentialService#decrypt}: 明文密码是本导出的核心用途
 * (用户拿旧密码清单 → 同步新密码 → 批量导入回灌), 单行解不开写 "解密失败" 继续,
 * 绝不让一行废密文 500 掉整个导出 —— 与 {@code HostCredentialService} "解密失败返回 null"
 * 的既有契约对齐.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountExportService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 密码列解密失败的占位文案 (密文在但当前 AES key 解不开 — dev key 切换的存量现象) */
    static final String DECRYPT_FAILED_TEXT = "解密失败";

    private final HostAccountMapper accountMapper;
    private final HostAccountCheckLogMapper checkLogMapper;
    private final AccountLabelRelationMapper labelRelationMapper;
    private final IAccountLabelService accountLabelService;
    private final IHostService hostService;
    private final HostCredentialService credentialService;

    /**
     * 装配导出行 (列顺序与 {@link AccountExportExcelTemplate#COLUMN_HEADERS} 一一对应).
     *
     * @param timezone IANA 时区名 (前端 settings store 传入); 非法/缺省回退 UTC
     * @param scope    导出范围 (Controller 已 fail-closed 解析, 不存在非法值)
     * @return 行数据, 每行 11 个字符串单元格
     */
    public List<List<String>> loadRows(String timezone, AccountExportScope scope) {
        ZoneId zone = resolveZone(timezone);
        List<HostAccount> accounts = switch (scope) {
            case FAILED -> accountMapper.selectFailedAccounts();
            case SUCCESS -> accountMapper.selectSuccessAccounts();
            case ALL -> accountMapper.selectAllAccounts();
        };
        if (accounts.isEmpty()) {
            return List.of();
        }

        List<String> ids = accounts.stream().map(HostAccount::getId).toList();
        List<String> hostIds = accounts.stream()
                .map(HostAccount::getHostId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<String, Host> hostMap = hostService.listByIds(hostIds).stream()
                .collect(java.util.stream.Collectors.toMap(Host::getId, h -> h));
        Map<String, String> failMessages = loadLatestFailMessages(ids);
        Map<String, String> labelNames = loadAccountLabelNames(ids);

        return accounts.stream()
                .map(a -> toRow(a, hostMap.get(a.getHostId()),
                        // "失败原因"列仅 FAILED 行有值; 其余行传 null → toRow 写空
                        a.getLastCheckResult() == CheckResult.FAILED ? failMessages.get(a.getId()) : null,
                        labelNames.getOrDefault(a.getId(), ""), zone))
                .toList();
    }

    private List<String> toRow(HostAccount account, Host host, String failMessage,
                               String labels, ZoneId zone) {
        // 密码三态: 无密文 → 空串 (本就没有密码, 不是解密失败); 解不开 → 占位文案
        String cipher = account.getPassword();
        String password = cipher == null ? "" : Objects.requireNonNullElse(
                credentialService.decrypt(cipher), DECRYPT_FAILED_TEXT);
        return List.of(
                account.getIp(),
                host != null ? orEmpty(host.getHostname()) : "",
                account.getUsername(),
                password,
                account.getAccountType() != null ? account.getAccountType().name() : "",
                labels,
                formatTime(account.getLastCheckTime(), zone),
                checkResultLabel(account.getLastCheckResult()),
                account.getLastCheckCategory() != null ? account.getLastCheckCategory().name() : "",
                failMessage != null ? failMessage : "",
                expireCell(account, zone)
        );
    }

    /** "校验结果"列: FAILED→失败 / SUCCESS→成功 / NULL→未校验 (与列表页筛选同词表) */
    private static String checkResultLabel(CheckResult result) {
        return switch (result == null ? CheckResult.UNCHECKED : result) {
            case UNCHECKED -> "未校验";
            case SUCCESS -> "成功";
            case FAILED -> "失败";
        };
    }

    /**
     * 密码过期时间三态 (成对读 expireTime + pending, 与详情页口径一致):
     * 有时间 → 格式化值 (pending=true 时仅表示待回查, 值仍展示);
     * 无时间 + 待查询 → "待查询"; 无时间 + 已确认 → "永不过期" (getExpireTime never 语义).
     */
    private String expireCell(HostAccount account, ZoneId zone) {
        if (account.getPasswordExpireTime() != null) {
            return formatTime(account.getPasswordExpireTime(), zone);
        }
        return Boolean.TRUE.equals(account.getPasswordExpirePending()) ? "待查询" : "永不过期";
    }

    /** 批量反查每个账号最近一条 LOGIN_CHECK 历史的 message; 同秒多行取先到的一条 */
    private Map<String, String> loadLatestFailMessages(List<String> accountIds) {
        Map<String, String> result = new HashMap<>();
        for (Map<String, Object> row : checkLogMapper.selectLatestLoginCheckMessages(accountIds)) {
            Object accountId = row.get("accountId");
            if (accountId == null) continue;
            Object message = row.get("message");
            result.putIfAbsent(accountId.toString(), message != null ? message.toString() : "");
        }
        return result;
    }

    /** 账号标签 id→名称映射 (关联表批量 + 标签全量建映射, 两次查询覆盖全部行) */
    private Map<String, String> loadAccountLabelNames(List<String> accountIds) {
        Map<String, String> labelIdToName = new HashMap<>();
        for (AccountLabel label : accountLabelService.list()) {
            labelIdToName.put(label.getId(), label.getLabelName());
        }
        Map<String, StringBuilder> namesByAccount = new HashMap<>();
        for (AccountLabelRelation rel : labelRelationMapper.selectByAccountIds(accountIds)) {
            String name = labelIdToName.get(rel.getLabelId());
            if (name == null) continue;  // 悬挂关联 (标签已删) 不产出脏单元格
            namesByAccount.computeIfAbsent(rel.getAccountId(), k -> new StringBuilder())
                    .append(namesByAccount.get(rel.getAccountId()).length() > 0 ? "、" : "")
                    .append(name);
        }
        Map<String, String> result = new HashMap<>();
        namesByAccount.forEach((k, v) -> result.put(k, v.toString()));
        return result;
    }

    private static String formatTime(Instant time, ZoneId zone) {
        return time != null ? TIME_FORMAT.withZone(zone).format(time) : "";
    }

    /** 时区解析: null/空白/非法一律回退 UTC, 不让导出因时区参数 400 */
    private static ZoneId resolveZone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(timezone);
        } catch (Exception e) {
            log.warn("[账号导出] 非法时区参数 {}, 回退 UTC", timezone);
            return ZoneOffset.UTC;
        }
    }

    private static String orEmpty(String s) {
        return s != null ? s : "";
    }
}
