package io.github.alablan.stoneplus.systemd.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdLabelRelation;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.mapper.SystemdLabelRelationMapper;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdCommands;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * systemd 服务纳管 Service 实现.
 * <p>
 * 详细范围 / 校验语义见 {@link ISystemdService}.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SystemdServiceImpl extends ServiceImpl<SystemdServiceMapper, SystemdService>
        implements ISystemdService {

    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;
    private final SystemdLabelRelationMapper labelRelationMapper;
    private final SystemdProber prober;

    // ============== 写操作 ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SystemdService create(SystemdService entity, List<String> labelIds) {
        // ===== 业务校验 =====
        Host host = hostMapper.selectById(entity.getHostId());
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        if (host.getStatus() == HostStatus.DISABLED) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_HOST_DISABLED);
        }
        HostAccount account = hostAccountMapper.selectById(entity.getAccountId());
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }
        if (!account.getHostId().equals(entity.getHostId())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
        }
        validateUnitName(entity.getUnitName());
        // (hostId, unitName) 同主机下唯一 (DB uk_host_unit 兜底, 此处先快速查)
        if (baseMapper.selectByHostIdAndUnitName(entity.getHostId(), entity.getUnitName()) != null) {
            throw new BusinessException(ResultCode.SYSTEMD_UNIT_DUPLICATE);
        }

        // ===== 默认填充 =====
        entity.setId(null);                       // MyBatis-Plus 雪花 ID 由 ASSIGN_ID 自动生成
        // 入口模式: 未显式传 (老调用方 / 直接构造 entity) 兜底 TO_INSTALL —
        // 保守语义: 未声明"远端已存在"就按"还没装"处理, 门禁上只放行探活
        entity.setEntryMode(entity.getEntryMode() != null
                ? entity.getEntryMode() : SystemdEntryMode.TO_INSTALL);
        entity.setServiceState(SystemdServiceState.UNKNOWN);
        entity.setLoadState(null);
        entity.setUnitFileState(null);
        entity.setSubState(null);
        entity.setMainPid(null);
        entity.setDescription(null);
        entity.setLastChangeCode(null);
        entity.setLastChangeMessage(null);
        entity.setLastSyncAt(null);
        entity.setLastSyncSuccess(null);          // null = 从未同步过 (区别于 false = 同步失败)
        entity.setLastSyncError(null);
        // 审计字段 (createTime / updateTime / createBy / updateBy / version) 由 AuditFillHandler 自动填
        save(entity);

        if (labelIds != null && !labelIds.isEmpty()) {
            bindLabels(entity.getId(), labelIds);
        }
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SystemdService update(String id, SystemdService entity) {
        SystemdService existing = getById(id);

        // 字段白名单: 仅允许改 accountId / unitName; hostId 不可改 (改归属 = 删了重建)
        if (entity.getAccountId() != null && !entity.getAccountId().equals(existing.getAccountId())) {
            HostAccount account = hostAccountMapper.selectById(entity.getAccountId());
            if (account == null) {
                throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
            }
            if (!account.getHostId().equals(existing.getHostId())) {
                throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
            }
            existing.setAccountId(entity.getAccountId());
        }
        if (entity.getUnitName() != null && !entity.getUnitName().equals(existing.getUnitName())) {
            validateUnitName(entity.getUnitName());
            SystemdService dup = baseMapper.selectByHostIdAndUnitName(
                    existing.getHostId(), entity.getUnitName());
            if (dup != null && !dup.getId().equals(id)) {
                throw new BusinessException(ResultCode.SYSTEMD_UNIT_DUPLICATE);
            }
            existing.setUnitName(entity.getUnitName());
            // 快照字段指向旧 unit — 保留不清, 由下次同步刷新 (前端提示重新同步)
        }

        // existing 已是 DB 加载对象, version 自动是 DB 当前值, 直接 update 即可 (乐观锁生效)
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        SystemdService existing = getById(id);
        // v4 (2026-09-01, 对齐进程纳管): 任何状态 (含 RUNNING) 都允许强制删除 —
        // unit 由 systemd 托管, 删除纳管记录只是平台不再管理, unit 不会被停止
        // (区别于进程纳管的孤儿语义: systemd 会继续守护进程, 无失联风险);
        // 前端确认框已前置提示 + 输入「删除」关键字确认
        // 业务层级联 (无 FK, 由事务保证一致性): 先清服务-标签关联, 再删纳管本身
        labelRelationMapper.deleteByServiceId(id);
        removeById(id);
    }

    // ============== 读操作 ==============

    @Override
    public SystemdService getById(String id) {
        SystemdService entity = getOne(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getId, id));
        if (entity == null) {
            throw new BusinessException(ResultCode.SYSTEMD_SERVICE_NOT_FOUND);
        }
        return entity;
    }

    @Override
    public List<SystemdService> listByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return baseMapper.selectBatchIds(ids);
    }

    @Override
    public List<SystemdService> listAll() {
        return list();
    }

    @Override
    public List<SystemdService> listByState(SystemdServiceState state) {
        if (state == null) {
            return list();
        }
        return list(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getServiceState, state));
    }

    @Override
    public Map<SystemdServiceState, Long> countByState() {
        Map<SystemdServiceState, Long> result = new EnumMap<>(SystemdServiceState.class);
        for (SystemdServiceState state : SystemdServiceState.values()) {
            result.put(state, 0L);
        }
        for (SystemdServiceMapper.KeyCount kc : baseMapper.countGroupByState()) {
            result.put(SystemdServiceState.valueOf(kc.k()), kc.c());
        }
        return result;
    }

    // ============== 级联删除 (内部入口) ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByHostId(String hostId) {
        if (hostId == null || hostId.isBlank()) return;
        // host 删除时远端机器都不存在了, 纳管记录没意义保留, RUNNING 校验这里不适用
        List<SystemdService> services = list(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getHostId, hostId));
        if (!services.isEmpty()) {
            labelRelationMapper.deleteByServiceIds(services.stream().map(SystemdService::getId).toList());
        }
        baseMapper.delete(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getHostId, hostId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByAccountId(String accountId) {
        if (accountId == null || accountId.isBlank()) return;
        // account 删除时该账号 SSH 上不去了, 纳管记录没意义保留
        List<SystemdService> services = list(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getAccountId, accountId));
        if (!services.isEmpty()) {
            labelRelationMapper.deleteByServiceIds(services.stream().map(SystemdService::getId).toList());
        }
        baseMapper.delete(new LambdaQueryWrapper<SystemdService>()
                .eq(SystemdService::getAccountId, accountId));
    }

    // ============== 服务标签 (1:n, systemd_label_relation) ==============

    @Override
    public List<String> getLabelIds(String id) {
        getById(id);  // 校验存在
        return labelRelationMapper.selectLabelIdsByServiceId(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateLabels(String id, List<String> labelIds) {
        getById(id);  // 校验存在
        // 全量替换: 先清空该服务全部关联, 再批量插入 (1:n)
        labelRelationMapper.deleteByServiceId(id);
        if (labelIds != null && !labelIds.isEmpty()) {
            bindLabels(id, labelIds);
        }
    }

    @Override
    public Map<String, List<String>> mapLabelIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        // 批量查询避免 N+1: 一次 IN 查询 + 内存分组 (service_id -> label_id 列表)
        Map<String, List<String>> result = new HashMap<>();
        for (SystemdLabelRelation r : labelRelationMapper.selectByServiceIds(ids)) {
            result.computeIfAbsent(r.getServiceId(), k -> new ArrayList<>()).add(r.getLabelId());
        }
        return result;
    }

    private void bindLabels(String serviceId, List<String> labelIds) {
        Instant now = Instant.now();
        List<SystemdLabelRelation> list = labelIds.stream()
                .distinct()
                .map(lid -> {
                    SystemdLabelRelation r = new SystemdLabelRelation();
                    r.setServiceId(serviceId);
                    r.setLabelId(lid);
                    r.setCreateTime(now);
                    return r;
                })
                .toList();
        labelRelationMapper.batchInsert(list);
    }

    // ============== 分页 ==============

    @Override
    public PageResult<SystemdService> page(PageQuery query, String hostId, String accountId,
                                           SystemdServiceState state, String keyword,
                                           List<String> labelIds, LabelMatchMode labelMatch) {
        LambdaQueryWrapper<SystemdService> wrapper = new LambdaQueryWrapper<>();
        if (hostId != null && !hostId.isBlank()) {
            wrapper.eq(SystemdService::getHostId, hostId);
        }
        if (accountId != null && !accountId.isBlank()) {
            wrapper.eq(SystemdService::getAccountId, accountId);
        }
        if (state != null) {
            wrapper.eq(SystemdService::getServiceState, state);
        }
        if (keyword != null && !keyword.isBlank()) {
            // 跨表模糊: unit 名 OR 部署主机 IP/hostname OR 账号用户名 (同进程纳管分页模式)
            List<String> hostIds = hostMapper.selectList(new LambdaQueryWrapper<Host>()
                            .like(Host::getIp, keyword)
                            .or().like(Host::getHostname, keyword))
                    .stream().map(Host::getId).toList();
            List<String> accountIds = hostAccountMapper.selectList(new LambdaQueryWrapper<HostAccount>()
                            .like(HostAccount::getUsername, keyword))
                    .stream().map(HostAccount::getId).toList();
            wrapper.and(w -> {
                w.like(SystemdService::getUnitName, keyword);
                if (!hostIds.isEmpty()) {
                    w.or().in(SystemdService::getHostId, hostIds);
                }
                if (!accountIds.isEmpty()) {
                    w.or().in(SystemdService::getAccountId, accountIds);
                }
            });
        }
        // 标签筛选 (2026-09-09): 与 ProcessManagedServiceImpl.page 同构 — ALL 交集 (空集短路) / ANY 并集;
        // labelIds 含不存在标签 → 宽容空页, 不抛异常 (与 host/account 标签筛选口径一致)
        if (labelIds != null && !labelIds.isEmpty()) {
            LabelMatchMode mode = labelMatch == null ? LabelMatchMode.ALL : labelMatch;
            Set<String> matched = null;
            for (String labelId : labelIds) {
                Set<String> ids = new HashSet<>(labelRelationMapper.selectServiceIdsByLabelId(labelId));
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
            wrapper.in(SystemdService::getId, matched);
        }
        wrapper.orderByDesc(SystemdService::getUpdateTime);
        Page<SystemdService> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }

    // ============== 探测 / 操作结果写库入口 ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SystemdService applySnapshot(String id, SystemdUnitSnapshot snapshot,
                                        SystemdServiceState newState, String code, String message) {
        SystemdService existing = getById(id);
        existing.setServiceState(newState);
        existing.setLoadState(snapshot.loadState());
        existing.setUnitFileState(snapshot.unitFileState());
        existing.setSubState(snapshot.subState());
        existing.setMainPid(snapshot.mainPid());
        existing.setDescription(snapshot.description());
        existing.setLastSyncAt(Instant.now());
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        // 探测拿到权威答案即算同步成功 — 即便答案是 UNTRACKED (unit 没了),
        // 那也是一次成功探测, 失败标记要清掉, 否则会残留上一次的过期告警
        existing.setLastSyncSuccess(Boolean.TRUE);
        existing.setLastSyncError(null);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SystemdService applyActionResult(String id, SystemdServiceState newState,
                                            String code, String message, SystemdUnitSnapshot snapshot) {
        if (snapshot != null) {
            // 操作后回查成功 → 全量刷新 (含 lastSyncAt + 同步成功标记)
            return applySnapshot(id, snapshot, newState, code, message);
        }
        // 回查失败 → 只写业务态 + 变更审计, 不动快照字段 (避免用空值覆盖最近一次有效快照)
        SystemdService existing = getById(id);
        existing.setServiceState(newState);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        updateById(existing);
        return existing;
    }

    @Override
    public SystemdService syncStatus(String id) {
        SystemdService existing = getById(id);
        SystemdUnitSnapshot snapshot;
        try {
            // 慢操作放在事务外 — 秒级 SSH 探测不该长占数据库连接
            snapshot = prober.probe(existing.getHostId(), existing.getAccountId(), existing.getUnitName());
        } catch (Exception e) {
            // 探测失败: 不改业务态, 落失败原因后返回当前记录 (前端展示"为什么失败")
            log.warn("[systemd syncStatus] 探活失败: serviceId={} reason={}", id, e.getMessage());
            // markSyncFailure 内部 .name() 落字符串, 与枚举化前完全一致
            return markSyncFailure(id, SystemdChangeCode.SYNC_CMD_FAILED.name(), e.getMessage());
        }
        SystemdServiceState state = SystemdCommands.mapState(
                snapshot.loadState(), snapshot.activeState(), snapshot.subState());
        // 追踪丢失单独给 code: 探测本身是成功的, 但答案是"unit 没了"
        boolean untracked = state == SystemdServiceState.UNTRACKED;
        SystemdChangeCode syncCode = untracked
                ? SystemdChangeCode.SYNC_UNTRACKED
                : SystemdChangeCode.SYNC_OK;
        // message 拼装与 SystemdStatusSyncResultHandler.onSuccess 同构: 基句走枚举 message,
        // 动态上下文由调用方附加 (仅追踪丢失补一句原因, 正常同步不加 ActiveState — 业务态标签已表达)
        // 追踪丢失原因: unit 文件可能被删除 / 改名 / 屏蔽 — 用户常因改 service 名后旧名失效而遇到
        String syncMessage = syncCode.message()
                + (untracked ? "（远端 unit 不存在、已改名或已被屏蔽）" : "");
        return applySnapshot(id, snapshot, state, syncCode.name(), syncMessage);
    }

    @Override
    public List<SystemdUnitEntry> discoverUnits(String hostId, String accountId) {
        return prober.discoverUnits(hostId, accountId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SystemdService markSyncFailure(String id, String code, String message) {
        SystemdService existing = getById(id);
        // 核心约定: 失败不改 serviceState (保自愈), 只写失败详情供前端告警
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        existing.setLastSyncSuccess(Boolean.FALSE);
        existing.setLastSyncError(clipMessage(message));
        // lastSyncAt 保持不动 — 语义是"最近一次成功探测时刻"
        updateById(existing);
        return existing;
    }

    // ============== 私有校验 ==============

    /**
     * last_change_message 列是 varchar(255) — 错误消息可能含完整命令输出,
     * 统一截断到 250 字符防 Data too long 写库失败 (同进程纳管约定).
     */
    private static final int MAX_CHANGE_MESSAGE = 250;

    private static String clipMessage(String message) {
        if (message == null) return null;
        return message.length() <= MAX_CHANGE_MESSAGE
                ? message
                : message.substring(0, MAX_CHANGE_MESSAGE) + "...";
    }

    /**
     * unit 名合法性 (防命令注入) — 校验通过后直接拼命令, 不 shellQuote.
     */
    private static void validateUnitName(String unitName) {
        if (!SystemdCommands.isValidUnitName(unitName)) {
            throw new BusinessException(ResultCode.SYSTEMD_UNIT_NAME_INVALID,
                    "unit 名非法: " + unitName);
        }
    }
}
