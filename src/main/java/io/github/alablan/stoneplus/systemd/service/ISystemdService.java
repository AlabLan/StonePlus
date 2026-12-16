package io.github.alablan.stoneplus.systemd.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;

import java.util.List;
import java.util.Map;

/**
 * systemd 服务纳管服务.
 * <p>
 * 范围: systemd_service 表的 CRUD + 校验 + 标签 + 探测/操作结果写库入口.
 * <p>
 * 与 {@code IProcessManagedService} (特征匹配纳管) 并行的独立业务域:
 * systemd 是权威真相源, 无特征匹配/绑定/漂移流程 — 状态由 {@code systemctl show}
 * 快照全量刷新.
 * <p>
 * 删除语义: 真删 + 业务层级联.
 * <ul>
 *     <li>{@link #delete(String)} 真删单条 (RUNNING 状态拒绝, 防"平台失联服务在跑")</li>
 *     <li>{@link #deleteByHostId(String)} host 删除时级联清该 host 下所有纳管 (内部用)</li>
 *     <li>{@link #deleteByAccountId(String)} account 删除时级联清该 account 下所有纳管 (内部用)</li>
 * </ul>
 *
 * <h2>写库边界</h2>
 * <ul>
 *     <li>create/update 只写用户配置 (hostId / accountId / unitName); 业务态字段
 *     (serviceState / 快照字段 / lastChange* / lastSyncAt) 由探测与操作链路写入</li>
 *     <li>初始 serviceState 必为 UNKNOWN (Service 层硬约束)</li>
 *     <li>SSH/探测失败一律不改业务态, 等下次同步自愈 (同进程探活约定)</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface ISystemdService {

    /**
     * 创建纳管.
     * <p>
     * 业务校验:
     * <ul>
     *     <li>host 存在 + 未禁用 (DISABLED 拒绝, 复用主机纳管码)</li>
     *     <li>account 存在 + 归属 host_id 与上面一致</li>
     *     <li>unitName 合法 (字符集 / 首字符 / 长度, 见 {@code SystemdCommands.isValidUnitName})</li>
     *     <li>(hostId, unitName) 同主机下唯一 (DB uk_host_unit 兜底)</li>
     * </ul>
     * 不校验 unit 在远端是否存在 — 这是 {@link io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode#TO_INSTALL}
     * 入口的合法场景 (先录入, 后去机器上装服务).
     * <p>
     * 默认填充:
     * <ul>
     *     <li>{@code entryMode} 取 entity 传入值 (null 兜底为 {@code TO_INSTALL})</li>
     *     <li>{@code serviceState} = UNKNOWN, 快照字段全 NULL, 同步结果字段全 NULL</li>
     * </ul>
     * {@code labelIds} 非空时同事务绑定标签 (共用 {@code process_label} 定义).
     * <p>
     * EXISTING 入口的实时探活由调用方 (Controller) 在纳管成功后触发 — 本方法只落
     * UNKNOWN 初始态, 不持有 SSH 连接.
     */
    SystemdService create(SystemdService entity, List<String> labelIds);

    /**
     * 更新纳管配置.
     * <p>
     * 字段白名单: 仅允许改 {@code accountId} / {@code unitName}. hostId 不可改.
     * 改 unitName 时重新跑合法性 + 同主机唯一性校验; 改 accountId 时校验账号归属同 host.
     * 业务态字段由探测/操作链路维护, 不接受外部覆盖.
     */
    SystemdService update(String id, SystemdService entity);

    /**
     * 真删单条.
     * <p>
     * <strong>RUNNING 状态拒绝删除</strong> — 防"平台失联但服务在跑"; 先停再删.
     * 级联清 {@code systemd_label_relation} 后删主表.
     */
    void delete(String id);

    /**
     * 通过主键查 (不存在抛 SYSTEMD_SERVICE_NOT_FOUND).
     */
    SystemdService getById(String id);

    /**
     * 按 id 列表批量查 (宽容, selectBatchIds 静默忽略已删 ID).
     */
    List<SystemdService> listByIds(List<String> ids);

    /**
     * 全量列表 (调度 ALL 模式 / 状态同步发现手段用).
     */
    List<SystemdService> listAll();

    /**
     * 按业务态列表 (调度按态过滤用).
     *
     * @param state 业务态过滤; null = 全部
     */
    List<SystemdService> listByState(SystemdServiceState state);

    /**
     * 全局按业务态分组计数 (清单页头部状态统计条用).
     * <p>
     * 返回 Map 保证全部态键齐全 (mapper 只返回有数据的态, 缺失的补 0) —
     * 前端按固定顺序渲染 chip, 不需要兜缺失键.
     */
    Map<SystemdServiceState, Long> countByState();

    /**
     * host 删除时级联清该 host 下所有纳管 (内部用, 不做 RUNNING 校验 —
     * host 被删时远端机器本身就不存在了, 纳管记录没意义保留).
     */
    void deleteByHostId(String hostId);

    /**
     * account 删除时级联清该 account 下所有纳管 (内部用, 同上语义).
     */
    void deleteByAccountId(String accountId);

    // ============== 服务标签 (1:n, systemd_label_relation; 标签定义共用 process_label) ==============

    /**
     * 查询服务已绑定的标签 id 列表.
     * <p>
     * 校验服务存在 (不存在抛 {@code SYSTEMD_SERVICE_NOT_FOUND}).
     */
    List<String> getLabelIds(String id);

    /**
     * 绑定服务标签 (1:n, <strong>全量替换</strong>): 先清空该服务全部关联, 再批量插入.
     * <p>
     * {@code labelIds} 为 null / 空 = 清空该服务标签; 内部 {@code distinct} 去重
     * (DB 唯一键 {@code uk_service_label} 兜底). 任意状态均可绑定, 不影响服务.
     */
    void updateLabels(String id, List<String> labelIds);

    /**
     * 批量查询 id → labelIds 映射 (分页 / 列表组装用, 一次 IN 查询避免 N+1).
     */
    Map<String, List<String>> mapLabelIds(List<String> ids);

    /**
     * 全局分页查询.
     * <p>
     * filter 维度:
     * <ul>
     *     <li>hostId / accountId / serviceState — 任一为空则不参与过滤</li>
     *     <li>keyword — 模糊匹配 unit 名 OR 主机 IP/hostname OR 账号用户名</li>
     *     <li>labelIds + labelMatch — 服务标签筛选 (2026-09-09): labelIds 空/不传不过滤;
     *         {@link LabelMatchMode#ALL} 同时含全部所选标签 (交集, 任一标签空集即短路空页),
     *         {@link LabelMatchMode#ANY} 含任一 (并集); labelMatch null 默认 ALL</li>
     * </ul>
     * 默认按 update_time DESC 排序 (最近变更在前).
     */
    PageResult<SystemdService> page(PageQuery query, String hostId, String accountId,
                                    SystemdServiceState state, String keyword,
                                    List<String> labelIds, LabelMatchMode labelMatch);

    // ============== 探测 / 操作结果写库入口 (ResultHandler + 同步端点用) ==============

    /**
     * 应用一次探测快照 (全量刷新) — statusSync op / 手动同步端点用.
     * <p>
     * 写入: 快照字段 (loadState / unitFileState / subState / mainPid / description) +
     * {@code serviceState} (调用方按 {@code SystemdCommands.mapState} 映射后传入) +
     * {@code lastSyncAt} = now + lastChangeCode / lastChangeMessage +
     * <strong>{@code lastSyncSuccess} = true 且清空 {@code lastSyncError}</strong>.
     */
    SystemdService applySnapshot(String id, SystemdUnitSnapshot snapshot,
                                 SystemdServiceState newState, String code, String message);

    /**
     * 应用一次操作结果 — start/stop/restart op 的 ResultHandler 用.
     * <p>
     * {@code snapshot} 非空 = 操作后回查成功, 走 {@link #applySnapshot} 全量刷新;
     * {@code snapshot} 为空 = 回查失败 (仅命令成功), 只写业务态 + lastChange*,
     * 不动快照字段与 lastSyncAt (避免用过期/空快照覆盖).
     */
    SystemdService applyActionResult(String id, SystemdServiceState newState,
                                     String code, String message, SystemdUnitSnapshot snapshot);

    /**
     * 同步探活 (手动端点 / EXISTING 入口纳管后首次采集用).
     * <p>
     * 自建 SSH 连接跑一次 {@code systemctl show}, 解析后全量落库并返回最新记录.
     * <p>
     * <strong>失败不抛异常</strong>: 探测失败 (SSH 连不上 / 非 systemd 主机 / systemctl 报错)
     * 走 {@link #markSyncFailure} 落失败详情后返回当前记录 — 调用方拿到的是
     * {@code lastSyncSuccess=false} + {@code lastSyncError} 的 VO, 前端据此展示告警.
     * 这样用户点"探活"失败时看到的是"为什么失败", 而不是一个无信息的 500.
     * <p>
     * 刻意<strong>不加 {@code @Transactional}</strong>: SSH 探测是秒级慢操作, 不应长占
     * 数据库连接; 落库交给 {@link #applySnapshot} / {@link #markSyncFailure} 各自的短事务.
     *
     * @param id 纳管记录 ID
     * @return 探活后的最新记录 (含刷新出的业务态或失败原因)
     */
    SystemdService syncStatus(String id);

    /**
     * 列举远端主机上的全部 service unit — 纳管创建页"选 unit"的候选来源.
     * <p>
     * 同步阻塞执行 (两条 systemctl 枚举命令), 结果供前端纯前端筛选 + 单选.
     *
     * @param hostId    主机 ID
     * @param accountId SSH 账号 ID (须归属该主机)
     * @throws BusinessException host/account 校验失败 / 密码解密失败 / SSH 连接异常
     * @throws SystemdProber.SystemdProbeException 主机非 systemd (systemctl 不存在) 或命令报错 —
     *                               这类失败要抛给前端明确提示"该主机不支持 systemd",
     *                               不能静默返回空列表让用户以为"这台机器没有服务"
     */
    List<SystemdUnitEntry> discoverUnits(String hostId, String accountId);

    /**
     * 标记一次同步/探测失败 — ResultHandler 的 {@code onFailure} 用.
     * <p>
     * <strong>刻意不改 {@code serviceState}</strong>: 保持"失败不改业务态, 等下次同步自愈"
     * 的核心约定 (同 processHealthCheck). 但写入失败详情让用户在前端可感知:
     * <ul>
     *     <li>{@code lastSyncSuccess} = false</li>
     *     <li>{@code lastSyncError} = 失败原因 (已截断到列宽)</li>
     *     <li>{@code lastChangeCode} / {@code lastChangeMessage} = 传入的 code / message</li>
     * </ul>
     * {@code lastSyncAt} 不动 — 它语义是"最近一次<em>成功</em>探测时刻", 失败不应刷新.
     *
     * @param code    失败 code ({@code SYNC_CMD_FAILED} / {@code SYNC_AUTH_FAIL} / {@code START_CMD_FAILED} ...)
     * @param message 人类可读失败原因 (SSH 异常 / sudo 认证失败 / systemctl 报错 ...)
     */
    SystemdService markSyncFailure(String id, String code, String message);
}
