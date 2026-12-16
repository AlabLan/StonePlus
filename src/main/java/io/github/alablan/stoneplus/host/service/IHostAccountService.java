package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.host.dto.account.CheckStatsVO;
import io.github.alablan.stoneplus.host.dto.account.QuickAccountCreateRequest;
import io.github.alablan.stoneplus.host.dto.account.ServiceBriefVO;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 主机账号服务.
 * <p>
 * 范围: 一台机器上的多个账号 (ROOT / SUDO / NORMAL) 的 CRUD 与凭据管理.
 *
 * @author Yanglf
 */
public interface IHostAccountService {

    /**
     * 创建账号.
     * <p>
     * 密码字段若传入明文, 自动 AES 加密后入库. ip 字段由业务层从 host.ip 自动填, 不接受外部覆盖.
     * <p>
     * labelIds 可选: 创建时全量打标签 (null/空 = 不打标签); 与主机侧 {@code IHostService.create} 语义一致.
     */
    HostAccount create(String hostId, HostAccount account, List<String> labelIds);

    /**
     * 快速创建账号 (无需传 hostId).
     * <p>
     * 按 ip 自动 upsert host (已有则复用, 否则新建空壳 host @ {@code CreatedSource.IMPORT}),
     * 然后创建账号. 重复 {@code (ip, username)} 直接抛 {@code HOST_ACCOUNT_DUPLICATE}, 不覆盖.
     * <p>
     * 账号保存后发布 {@link io.github.alablan.stoneplus.host.event.AccountCreatedEvent},
     * 由监听器在事务 {@code AFTER_COMMIT} 后异步触发资产采集.
     * <p>
     * 整体事务: 创建失败时整个 {@code upsert host + create account} 一起回滚.
     */
    HostAccount quickCreate(QuickAccountCreateRequest req);  // 标签从 req.labelIds() 取, 与 create 同语义

    /** 更新账号; password 为 null 不动, 为空字符串视为清空, 否则重新加密; labelIds 为 null 不动, 空数组清空 */
    HostAccount update(String hostId, String accountId, HostAccount account, List<String> labelIds);

    /** 更新账号 (单 id 模式, AccountController 用); labelIds 为 null 不动, 空数组清空 */
    HostAccount update(String accountId, HostAccount account, List<String> labelIds);

    /** 真删账号 */
    void delete(String hostId, String accountId);

    /** 真删账号 (单 id 模式, AccountController 用) */
    void delete(String accountId);

    /**
     * 全局分页查询 (AccountController 用).
     * <p>
     * hostId / ip / accountType / keyword 任一为空则不参与过滤.
     * {@code lastCheckResult} 过滤最近一次 SSH 校验结果 (host_account.last_check_result):
     * {@link CheckResult#UNCHECKED} 走 {@code last_check_result IS NULL} 路径,
     * {@link CheckResult#SUCCESS} / {@link CheckResult#FAILED} 走精确匹配.
     * null 不参与过滤.
     * {@code lastCheckCategory} 非空时按失败分类过滤 (host_account.last_check_category, 仅 FAILED 行有值,
     * 隐含按失败行细分; 与 lastCheckResult 独立 AND 组合).
     * labelIds 非空时按标签过滤, {@code labelMatch} 控制语义: {@link LabelMatchMode#ANY} 并集
     * (历史 OR 行为, null 默认) / {@link LabelMatchMode#ALL} 交集 (同时含全部所选标签, 空集短路);
     * 含不存在标签宽容落空页, 不抛异常.
     */
    PageResult<HostAccount> page(PageQuery query, String hostId, String ip, AccountType accountType,
                                  String keyword, CheckResult lastCheckResult, FailureCategory lastCheckCategory,
                                  List<String> labelIds, LabelMatchMode labelMatch);

    /**
     * 账号轻量投影查询 (引用数据通道专用, 无分页全量).
     * <p>
     * 前身是 {@code /accounts/dict} 的 {@code listDict} — 随 SPEC_OPTION_CHANNEL
     * 端点收通道后改造保留: 只删 Controller 端点与 AccountDictVO, 查询逻辑留在 Service.
     * 仅投影 id / username / ip / accountType / hostId 五列 (Service 层 {@code .select} 限定,
     * 不查 password 等其余列), 与分页接口 {@link #page} 解耦:
     * 下拉框 / id→名称映射场景不需要 JOIN host / 标签 / lastCheck.
     *
     * @param hostId 限定 host (null = 全平台)
     */
    List<HostAccount> listSimple(String hostId);

    /**
     * 批量取账号 → labelIds 映射 (分页/列表组装 VO 用, 避免 N+1).
     * <p>
     * 返回 {@code Map<accountId, List<labelId>>}; 无标签的账号不出现或映射为空列表, 调用方按需兜底.
     */
    Map<String, List<String>> mapLabelIds(List<String> accountIds);

    /**
     * 批量取 accountId → username 映射 (进程/systemd VO 组装用, 避免 N+1).
     * <p>
     * 轻量投影只查 id+username 两列 (不拖 password 等重列); 已删除的 accountId
     * 不出现在映射里, 调用方 get() 得 null 按 fail-soft 展示「未知账号」.
     */
    Map<String, String> mapUsernamesByIds(List<String> accountIds);

    /**
     * 按标签取账号 id 列表 (OR 语义, 命中任一标签的账号, 并集去重).
     * <p>
     * 供按标签批量运维 (ops batch) 与定时调度 LABEL 模式解析目标用.
     */
    List<String> listAccountIdsByLabelIds(List<String> labelIds);

    /**
     * 临期账号分页查询 (AccountController 用): 快过期 + 已过期.
     * <p>
     * 判定: {@code password_expire_time != NULL && <= now + days}; 永不过期 (NULL) 排除.
     * 基于最近一次 getExpireTime 快照 (杨总定稿: 信任快照, 与调度 EXPIRING_WITHIN 语义一致).
     * 按过期时间升序 (最紧急的在前).
     *
     * @param days 未来天数窗口 (1-365)
     */
    PageResult<HostAccount> pageExpiring(PageQuery query, int days);

    /**
     * 服务引用账号页分页 (AccountController 用): 只取被 process_managed 引用的账号.
     * <p>
     * 先取 DISTINCT account_id (一次 SQL) → 按 id 集合分页, 无 N+1。不经过
     * {@link #listAllCheckable()}, 故 <b>不排除 DISABLED 主机下的账号</b>（D3, 与全量检测有意不同）。
     *
     * @param query    分页参数
     * @param onlyRisk true = 只留有风险账号 (未校验 / SSH 校验失败 / 密码快过期或已过期,
     *                 对齐前端风险等级 1-5; 过滤掉等级 6 正常账号)
     */
    PageResult<HostAccount> pageServiceReferenced(PageQuery query, boolean onlyRisk);

    /**
     * 动态目标模式 {@code SERVICE_REFERENCED} 的账号目标 (ScheduleTargetResolver 用).
     * <p>
     * DISTINCT account_id → {@link #listByIds} 批量取账号。取不到的孤儿 id 静默忽略;
     * <b>绝不经过 {@link #listAllCheckable(HostStatus)}, 不排除 DISABLED 主机账号</b>（D3 回归锁）。
     * 每次触发实时重算, 非固定名单。
     */
    List<HostAccount> listServiceReferenced();

    /**
     * 批量把 accountId → 其引用服务摘要列表 (服务引用账号页防 N+1).
     * <p>
     * 一次查 process_managed + 一次 username 映射 + 一次 hostIp 映射, 内存分组;
     * 未出现在映射里的 accountId 得空列表。每个列表按 businessState 活跃优先排序。
     */
    Map<String, List<ServiceBriefVO>> mapServiceBriefsByAccountIds(List<String> accountIds);

    /**
     * 孤儿引用服务 (账号已删、仍挂着的纳管记录) 的摘要列表, 供页头 alert 展示.
     */
    List<ServiceBriefVO> listOrphanReferencedServices();

    /** SSH 框架清理: 通过 (ip, username) 真删账号 */
    void deleteByIpAndUsername(String ip, String username);

    /** 通过主键查 (校验 hostId 归属) */
    HostAccount getById(String hostId, String accountId);

    /** 通过主键查 (无 hostId 校验, 供 AccountController 用) */
    HostAccount getById(String accountId);

    /** 按 id 列表批量查 */
    List<HostAccount> listByIds(List<String> accountIds);

    /** SSH 框架主入口: 通过 (ip, username) 查账号 */
    HostAccount getByIpAndUsername(String ip, String username);

    /** 列出某 host 下所有账号 */
    List<HostAccount> listByHostId(String hostId);

    /** 按 ip 列出该 IP 下所有账号 */
    List<HostAccount> listByIp(String ip);

    /** 列出所有启用 host 下的所有账号 (供 checkSsh 等 Operation 默认行为) */
    List<HostAccount> listAllEnabled();

    /**
     * 列出"可检查" host (UNVERIFIED + VERIFIED + FAILED) 下的所有账号 — 排除 DISABLED.
     * <p>
     * 用于 {@code POST /accounts/check-all} 全量检查入口. 与 {@link #listAllEnabled} 的
     * 区别是: 本方法额外包含 FAILED host 下的账号, 用于诊断采集失败的资产是否还能 SSH 登录.
     */
    List<HostAccount> listAllCheckable();

    /**
     * 列出"可检查"账号, 按指定 host.status 单值过滤.
     * <p>
     * 实现语义: 账号所属 host 的 status 等于 {@code hostStatusFilter}; DISABLED 由 wrapper 强制排除.
     * <p>
     * {@code hostStatusFilter == null} 时行为对齐 {@link #listAllCheckable()} (UNVERIFIED+VERIFIED+FAILED).
     * <p>
     * 注意: 这里只接受<b>单值</b> host.status, 不接受多状态 OR 组合. Controller 层全量入口的 {@code hostStatusFilter}
     * 即对应本字段; 业务侧如需"包含 VERIFIED"语义, 应直接传 {@link HostStatus#VERIFIED}.
     *
     * @param hostStatusFilter null = 默认全集; 非 null = 按指定 host.status 过滤
     */
    List<HostAccount> listAllCheckable(HostStatus hostStatusFilter);

    /** 按 hostId 列表 + username 批量查 (供 SSH Operation 按标签批量取账号) */
    List<HostAccount> listByHostIdsAndUsername(List<String> hostIds, String username);

    /** 按 hostId 列表 + account_type 批量查 */
    List<HostAccount> listByHostIdsAndType(List<String> hostIds, io.github.alablan.stoneplus.host.entity.AccountType type);

    /**
     * 列出能对 targetUsername 执行特权操作 (passwd / sudo) 的 operator 候选.
     * <p>
     * 由 {@link io.github.alablan.stoneplus.host.entity.AccountType#canOperateOn} 过滤后,
     * 按 {@link io.github.alablan.stoneplus.host.entity.AccountType#getPrivilege} 降序排.
     */
    List<HostAccount> listOperators(String ip, String targetUsername);

    /** 更新密码 (自动加密) */
    void updatePassword(String accountId, String newPlainPassword);

    /**
     * changePassword (主机侧改密) 成功回写 — SPEC_CHANGE_PASSWORD §2.2.
     * <p>
     * 三件事一次做完 (同一事务), 避免三次调用之间出现"密文已换但过期时间还是旧的"这种中间态:
     * <ol>
     *   <li><b>平台密文换成新密码</b>: 入参直接就是<b>密文</b> (提交侧已加密) —— 明文不进这一层,
     *       少一次加解密, 也少一处明文可能被落日志的地方</li>
     *   <li><b>过期时间三态成对置位</b>:
     *       {@code expireVerified=true} → 写回查值 (never 时为 NULL) 且 pending=false;
     *       {@code false} → 时间原样不动 + pending=true (等下次 getExpireTime 重查).
     *       <b>绝不落 "NULL + pending=false" 的组合</b> —— 那在全项目被定义为"已确认永不过期"</li>
     *   <li><b>最近校验回到待验证</b>: {@code last_check_time / last_check_result /
     *       last_check_category} 三列清空 (2026-09-17 用户实测定稿) —— chpasswd 写 shadow
     *       成功 ≠ 登录验证通过 (nologin / 禁密码认证的账号 shadow 照样被改), 记 SUCCESS
     *       会高估证据强度. 改密后由 checkSsh 用已同步的新密码闭环, 那才是登录验证</li>
     * </ol>
     *
     * @param accountId       目标账号 ID
     * @param newPasswordCipher 新密码的 AES 密文 (不是明文)
     * @param afterExpireTime  回查到的过期时间 (UTC); 仅在 expireVerified=true 时被采用
     * @param afterNeverExpire 回查确认为永不过期; true 时写 NULL
     * @param expireVerified   过期时间回查是否成功 —— 决定走"写值 + 清 pending"还是"不动 + 置 pending"
     */
    void applyHostChangePasswordSuccess(String accountId, String newPasswordCipher,
                                        Instant afterExpireTime, boolean afterNeverExpire,
                                        boolean expireVerified);

    /** 更新密码过期时间 (UTC Instant) */
    void updatePasswordExpireTime(String accountId, Instant expireTime);

    /**
     * 清除 password_expire_pending 标记 (设为 0).
     * <p>
     * 用于 getExpireTime 成功后表示"过期时间已确认"; never 路径下 expireTime=NULL 但仍需清 pending.
     * 与 {@link #updatePasswordExpireTime} 保持独立, 调用方按需组合 (避免一个方法承担两种语义).
     */
    void clearExpirePending(String accountId);

    /**
     * 显式设置 password_expire_pending 标记.
     * <p>
     * 主要供测试 / 运维场景造数据 (例如批量重置 pending 标志); 生产流程不调用.
     */
    void setExpirePending(String accountId, boolean pending);

    /**
     * 快照当前 password_expire_time (UTC Instant, 可能为 NULL).
     * <p>
     * 主要供 {@code resetExpiry ResultHandler} 在写 {@code reset_expiry_log} 前取 before_expire_time 用.
     * <p>
     * 返回 NULL 的语义 (与 {@link #isNeverExpire} 配合读):
     * <ul>
     *     <li>NULL + password_expire_pending=false → 已确认永不过期</li>
     *     <li>NULL + password_expire_pending=true  → 未查询过, 等待 getExpireTime</li>
     * </ul>
     * 调用方应同时调 {@link #isNeverExpire} 区分.
     */
    Instant getPasswordExpireTimeSnapshot(String accountId);

    /**
     * 当前账号是否已确认"永不过期".
     * <p>
     * 判定:{@code password_expire_time == NULL && password_expire_pending == false}.
     * <p>
     * 供 {@code resetExpiry ResultHandler} 写 {@code reset_expiry_log.before_never_expire /
     * after_never_expire} 标记用.
     */
    boolean isNeverExpire(String accountId);

    /**
     * 凭据校验回调: 写入最后验证时间和结果 (checkSsh 写入方).
     * <p>
     * 注意: 矛盾态 (STATE_UNKNOWN) 与未执行 (NOT_EXECUTED) <b>不会</b>调到这里 —— 它们由
     * Pipeline / ResultHandler 拦截, 目的是不让"没结论"污染这个字段.
     * changePassword 成功不写本方法 (最近校验回到"待验证", 见
     * {@link #applyHostChangePasswordSuccess}); 失败/矛盾态也不写 (状态保持不变).
     *
     * @param accountId 账号 ID
     * @param success   true = 成功 (category 应传 null, DB 列写 NULL)
     * @param category  失败分类 (success=false 时必填, success=true 时传 null)
     */
    void recordCheckResult(String accountId, boolean success, FailureCategory category);

    /**
     * 聚合账号 SSH 检测当前快照统计 (实时, 不带时间窗口).
     * <p>
     * 数据源 {@code host_account.last_check_result} / {@code last_check_category}:
     * <ul>
     *   <li>{@code totalCount} = 纳管账号总数 (对齐"账号总数" KPI)</li>
     *   <li>{@code successCount} = 最近一次校验 SUCCESS 的账号数</li>
     *   <li>{@code failedCount} = 最近一次校验 FAILED 的账号数</li>
     *   <li>7 分类 = 失败账号里按 {@code last_check_category} 拆分</li>
     * </ul>
     * <p>
     * 未校验账号 (last_check_time 为 NULL) 计入 {@code totalCount} 但不计入 success/failed/分类.
     *
     * @param hostId 限定 host (null = 全平台)
     * @return 当前快照统计
     */
    CheckStatsVO getCheckStats(String hostId);
}