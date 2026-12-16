package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.dto.PortFilterMode;
import io.github.alablan.stoneplus.process.dto.ProcessCandidateVO;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.entity.ProcessLabelRelation;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelRelationMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.IProcessExtraInfoService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.ConfirmBindResult;
import io.github.alablan.stoneplus.process.service.ProcessHealthCheckResult;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.process.service.internal.ProcStartTime;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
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
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 进程纳管 Service 实现.
 * <p>
 * 详细范围 / 校验语义见 {@link IProcessManagedService}.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessManagedServiceImpl extends ServiceImpl<ProcessManagedMapper, ProcessManaged>
        implements IProcessManagedService {

    /**
     * deploy_path 校验正则 — 不允许任何空白字符 + 不允许 shell 元字符.
     * <p>
     * 元字符列表 (SPEC §3.2): 含 shell 解释时可能产生副作用的字符;
     * 这里用黑名单而非白名单, 排除所有"已知不安全"字符, 允许 ASCII 字母 / 数字 /
     * 标准路径符号 (/-/_-.).
     * <p>
     * 启动时不再 shellQuote (路径 1 直接拼接到 {@code cd <deployPath> && setsid <execStart>}),
     * 所以 deploy_path 必须"自证安全" — 这是 service 层硬约束, 不是建议.
     */
    private static final Pattern DEPLOY_PATH_INVALID = Pattern.compile(
            "[\\s'\"`$\\\\|&;<>(){}\\[\\]*?!#~]+"
    );

    /** match_patterns JSON 反序列化的 {@link TypeReference} (List<String>) */
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;
    private final ProcessPatternMatcher patternMatcher;
    private final ProcessHealthChecker healthChecker;
    private final ProcessLabelRelationMapper labelRelationMapper;
    private final ITopologyService topologyService;
    private final IProcessExtraInfoService extraInfoService;

    // ============== 写操作 ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged create(ProcessManaged entity) {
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
        // 归一化先于查重与落库: /a/b/ 与 /a/b 物理同目录, 必须映射到同一串 —
        // 否则原串唯一索引 (uk_host_account_deploy_path) 与前置查重都拦不住
        // "同一物理目录注册两个实例"。存量不动 (不可变原则), 新数据从创建期收敛。
        entity.setDeployPath(normalizeDeployPath(entity.getDeployPath()));
        validateDeployPath(entity.getDeployPath());
        // 特征允许为空 (v2.3): 先建无特征草稿, 到详情页「特征匹配」再测试 / 保存 / 绑定。
        // 空数组在此归一化为 null; 非法 JSON 结构仍拒; 恒错配置 (包含∩排除 / cwd 非绝对路径) 仍拦。
        // 完整的"包含非空"校验留在特征保存入口 (updateMatchPatterns) 与消费点 (启动 / 绑定)。
        normalizeCreatePatterns(entity);
        validateSpecShape(ProcessPatternSpec.fromEntity(entity));
        // entryMode=PENDING → execStart 必填; RUNNING → 可空 (SPEC §2.2)
        if (entity.getEntryMode() == ProcessEntryMode.PENDING
                && (entity.getExecStart() == null || entity.getExecStart().isBlank())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_EXEC_START_REQUIRED);
        }
        // name 同 host 同账号下唯一 (DB uk_host_account_name 兜底, 此处先快速查) —
        // V26: 一台机器不同用户在不同目录跑同名实例合法, 唯一域从主机收窄到主机+SSH 账号
        if (baseMapper.selectByHostIdAccountIdAndName(
                entity.getHostId(), entity.getAccountId(), entity.getName()) != null) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NAME_DUPLICATE);
        }
        // deploy_path 同 host 同账号下唯一 (DB uk_host_account_deploy_path 兜底, V31) —
        // 路径是实例物理身份的一部分: 一个部署目录只纳管一个服务, 重复纳管会让启动 cd /
        // 特征匹配 / 后续发布定位互相串 (导入链路对此码降级 SKIPPED, 语义同 name 重复)
        if (baseMapper.selectByHostIdAccountIdAndPath(
                entity.getHostId(), entity.getAccountId(), entity.getDeployPath()) != null) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE);
        }

        // ===== 默认填充 =====
        entity.setId(null);                       // MyBatis-Plus 雪花 ID 由 ASSIGN_ID 自动生成
        entity.setBusinessState(ProcessBusinessState.DRAFT);
        entity.setMainPid(null);
        entity.setProcessUser(null);
        entity.setProcessCwd(null);
        entity.setProcessStartTime(null);
        entity.setPinnedCmdline(null);
        entity.setListeningPortsJson(null);          // 未采集/未知 (仅展示字段)
        entity.setLastMatchCount(null);
        entity.setLastChangeCode(null);
        entity.setLastChangeMessage(null);
        entity.setLastRestartAt(null);
        entity.setLastRestartCount(0);             // v1 始终 0
        // 审计字段 (createTime / updateTime / createBy / updateBy / version) 由 AuditFillHandler 自动填
        save(entity);
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged update(String id, ProcessManaged entity) {
        ProcessManaged existing = getById(id);

        // deploy_path 不可变 (V31, 三元组身份收口): 与 hostId / accountId 同类, 是"这个实例在哪"
        // 而非可调配置 — 改归属或迁移目录 = 删除后重新纳管。
        // 判据是"值不同才拒", 不是"传了就拒": 编辑弹窗把整个表单回传 (含未改的路径), 同值放行;
        // 空串 ≠ 原值 → 拒。抛在 updateById 之前 ⇒ 事务回滚, 任何字段都不会半更新。
        if (entity.getDeployPath() != null
                && !Objects.equals(entity.getDeployPath(), existing.getDeployPath())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_IMMUTABLE);
        }

        // 字段白名单: 仅允许改 name / entryMode / execStart / execStop (deployPath 只读, V31) —
        // 特征不在白名单 (v2 收口: 特征写入走唯一专用端点 updateMatchPatterns;
        // 此前 update 接受 matchPatternsJson 但前端从未使用, 属潜在后门已删)
        // hostId / accountId 不可改; 业务态字段由启停链路维护
        // name (v4, 2026-09-01): 服务名只是展示用 (业务关联按 processId), 允许改名 —
        // 校验同 host 同账号下唯一 (V26 收窄唯一域; accountId 不可改, 域固定) + 非空 (blank 拒绝)
        if (entity.getName() != null) {
            String newName = entity.getName();
            if (newName.isBlank()) {
                throw new BusinessException(ResultCode.PROCESS_MANAGED_NAME_INVALID);
            }
            ProcessManaged dup = baseMapper.selectByHostIdAccountIdAndName(
                    existing.getHostId(), existing.getAccountId(), newName);
            if (dup != null && !dup.getId().equals(id)) {
                throw new BusinessException(ResultCode.PROCESS_MANAGED_NAME_DUPLICATE);
            }
            existing.setName(newName);
        }
        if (entity.getEntryMode() != null) {
            existing.setEntryMode(entity.getEntryMode());
        }
        // execStart / execStop: 字段策略是全局 NOT_NULL (实体未挂 ALWAYS) ⇒ 传 null 不生成
        // SET 子句 = "不带即不动", 清空实际做不到; 传值即覆盖 (含覆盖为更短串)。
        // 前端编辑弹窗始终带原值回传, 行为等价于普通编辑。
        existing.setExecStart(entity.getExecStart());
        existing.setExecStop(entity.getExecStop());

        // entryMode 与 execStart 联合校验 (沿用 create 校验)
        if (existing.getEntryMode() == ProcessEntryMode.PENDING
                && (existing.getExecStart() == null || existing.getExecStart().isBlank())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_EXEC_START_REQUIRED);
        }

        // existing 已是 DB 加载对象, version 自动是 DB 当前值, 直接 update 即可 (乐观锁生效)
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        ProcessManaged existing = getById(id);
        // V32 (2026-11-07): 已纳入服务拓扑的纳管拒绝单删 — 直接删除会留下悬空归属,
        // 拦截并给出绑定摘要引导先解绑 (解绑后重新删除). 主机/账号删除级联不走此拦截 (见 deleteByHostId/ByAccountId).
        String bindingSummary = topologyService.describeBindingByProcessId(id);
        if (bindingSummary != null) {
            throw new BusinessException(ResultCode.PROCESS_TOPOLOGY_BOUND,
                    "该实例已加入服务拓扑 (" + bindingSummary + ")，请先移出服务集后再删除");
        }
        // v4 (2026-09-01): 任何状态 (含 ACTIVE) 都允许强制删除 — 删除后平台不再接管该服务.
        // ACTIVE 删除 = 进程在远端可能仍在运行, 删除后成为孤儿 (不再被探活/停止跟踪),
        // 前端确认框已前置提示「进程不会被自动停止」; 这是用户明确选择的强制删除语义.
        // 业务层级联 (无 FK, 由事务保证一致性): 先清服务-标签关联 + 扩展信息快照, 再删纳管本身
        labelRelationMapper.deleteByProcessId(id);
        extraInfoService.deleteByProcessIds(List.of(id));
        removeById(id);
    }

    // ============== 读操作 ==============

    @Override
    public ProcessManaged getById(String id) {
        ProcessManaged entity = getOne(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getId, id));
        if (entity == null) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NOT_FOUND);
        }
        return entity;
    }

    @Override
    public List<ProcessManaged> listByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return baseMapper.selectBatchIds(ids);
    }

    @Override
    public List<ProcessManaged> listByHostId(String hostId) {
        if (hostId == null || hostId.isBlank()) return List.of();
        return list(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getHostId, hostId));
    }

    @Override
    public List<ProcessManaged> listByAccountId(String accountId) {
        if (accountId == null || accountId.isBlank()) return List.of();
        return list(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getAccountId, accountId));
    }

    @Override
    public List<ProcessManaged> listByState(ProcessBusinessState state) {
        if (state == null) {
            return list();
        }
        return list(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getBusinessState, state));
    }

    @Override
    public Map<ProcessBusinessState, Long> countByState() {
        Map<ProcessBusinessState, Long> result = new EnumMap<>(ProcessBusinessState.class);
        for (ProcessBusinessState state : ProcessBusinessState.values()) {
            result.put(state, 0L);
        }
        for (ProcessManagedMapper.KeyCount kc : baseMapper.countGroupByState()) {
            ProcessBusinessState state = ProcessBusinessState.valueOf(kc.k());
            result.put(state, kc.c());
        }
        return result;
    }

    // ============== 级联删除 (内部入口) ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByHostId(String hostId) {
        if (hostId == null || hostId.isBlank()) return;
        // host 删除时远端机器都不存在了, 纳管记录没意义保留, ACTIVE 校验这里不适用
        // (与 HostServiceImpl.delete 同步级联语义对齐)
        List<ProcessManaged> managed = listByHostId(hostId);
        if (!managed.isEmpty()) {
            labelRelationMapper.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
            // 扩展信息快照级联 (V40, 展示专用, 随纳管一同清理)
            extraInfoService.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
            // V32: 主机删除级联 → 静默清理服务拓扑绑定 (不能挡主机生命周期, 与单删的拦截语义刻意不同)
            topologyService.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
        }
        baseMapper.delete(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getHostId, hostId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByAccountId(String accountId) {
        if (accountId == null || accountId.isBlank()) return;
        // account 删除时该账号 SSH 上不去了, 纳管记录没意义保留
        List<ProcessManaged> managed = listByAccountId(accountId);
        if (!managed.isEmpty()) {
            labelRelationMapper.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
            // 扩展信息快照级联 (V40, 展示专用, 随纳管一同清理)
            extraInfoService.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
            // V32: 账号删除级联 → 静默清理服务拓扑绑定 (同 deleteByHostId 语义)
            topologyService.deleteByProcessIds(managed.stream().map(ProcessManaged::getId).toList());
        }
        baseMapper.delete(new LambdaQueryWrapper<ProcessManaged>()
                .eq(ProcessManaged::getAccountId, accountId));
    }

    // ============== 服务标签 (1:n, process_label_relation) ==============

    @Override
    public List<String> getLabelIds(String id) {
        getById(id);  // 校验存在
        return labelRelationMapper.selectLabelIdsByProcessId(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateLabels(String id, List<String> labelIds) {
        getById(id);  // 校验存在
        // 全量替换: 先清空该服务全部关联, 再批量插入 (1:n)
        labelRelationMapper.deleteByProcessId(id);
        if (labelIds != null && !labelIds.isEmpty()) {
            Instant now = Instant.now();
            List<ProcessLabelRelation> list = labelIds.stream()
                    .distinct()
                    .map(lid -> {
                        ProcessLabelRelation r = new ProcessLabelRelation();
                        r.setProcessId(id);
                        r.setLabelId(lid);
                        r.setCreateTime(now);
                        return r;
                    })
                    .toList();
            labelRelationMapper.batchInsert(list);
        }
    }

    @Override
    public Map<String, List<String>> mapLabelIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        // 批量查询避免 N+1: 一次 IN 查询 + 内存分组 (process_id -> label_id 列表)
        Map<String, List<String>> result = new HashMap<>();
        for (ProcessLabelRelation r : labelRelationMapper.selectByProcessIds(ids)) {
            result.computeIfAbsent(r.getProcessId(), k -> new ArrayList<>()).add(r.getLabelId());
        }
        return result;
    }

    // ============== 分页 ==============

    @Override
    public PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                           ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                           String keyword, List<String> labelIds, LabelMatchMode labelMatch) {
        return page(query, hostId, accountId, entryMode, businessState,
                businessState == null ? null : List.of(businessState),
                keyword, labelIds, labelMatch);
    }

    @Override
    public PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                           ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                           List<ProcessBusinessState> businessStates,
                                           String keyword, List<String> labelIds, LabelMatchMode labelMatch) {
        return page(query, hostId, accountId, entryMode, businessState, businessStates,
                keyword, labelIds, labelMatch, null, null);
    }

    @Override
    public PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                           ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                           List<ProcessBusinessState> businessStates,
                                           String keyword, List<String> labelIds, LabelMatchMode labelMatch,
                                           PortFilterMode portFilter, Integer port) {
        LambdaQueryWrapper<ProcessManaged> wrapper = new LambdaQueryWrapper<>();
        if (hostId != null && !hostId.isBlank()) {
            wrapper.eq(ProcessManaged::getHostId, hostId);
        }
        if (accountId != null && !accountId.isBlank()) {
            wrapper.eq(ProcessManaged::getAccountId, accountId);
        }
        if (entryMode != null) {
            wrapper.eq(ProcessManaged::getEntryMode, entryMode);
        }
        if (businessState != null) {
            wrapper.eq(ProcessManaged::getBusinessState, businessState);
        }
        // 多值业务态 (批量操作候选列表, 2026-10-27): IN 查询 — 批量页操作条选中后
        // 一次拉出该操作全部候选状态, 分页场景不能前端过滤
        if (businessStates != null && !businessStates.isEmpty()) {
            wrapper.in(ProcessManaged::getBusinessState, businessStates);
        }
        if (keyword != null && !keyword.isBlank()) {
            // 跨表模糊: 服务名 OR 部署主机 IP/hostname OR 启动账号用户名 (服务清单页关键字搜索)
            // 先按 IP/hostname/username 命中收集 id, 再并入 wrapper (避免 join, 复用 BaseMapper)
            List<String> hostIds = hostMapper.selectList(new LambdaQueryWrapper<Host>()
                            .like(Host::getIp, keyword)
                            .or().like(Host::getHostname, keyword))
                    .stream().map(Host::getId).toList();
            List<String> accountIds = hostAccountMapper.selectList(new LambdaQueryWrapper<HostAccount>()
                            .like(HostAccount::getUsername, keyword))
                    .stream().map(HostAccount::getId).toList();
            wrapper.and(w -> {
                w.like(ProcessManaged::getName, keyword);
                if (!hostIds.isEmpty()) {
                    w.or().in(ProcessManaged::getHostId, hostIds);
                }
                if (!accountIds.isEmpty()) {
                    w.or().in(ProcessManaged::getAccountId, accountIds);
                }
            });
        }
        // 标签筛选 (2026-09-09): 循环取每标签命中的纳管 id 集合 (走 idx_label_id),
        // ALL = 交集 (任一标签空集即短路空页) / ANY = 并集 (对齐 host/account 标签筛选语义);
        // labelIds 含不存在标签 → 空集 (宽容空页, 不抛 30_044, 与 host/account 口径一致)
        if (labelIds != null && !labelIds.isEmpty()) {
            LabelMatchMode mode = labelMatch == null ? LabelMatchMode.ALL : labelMatch;
            Set<String> matched = null;
            for (String labelId : labelIds) {
                Set<String> ids = new HashSet<>(labelRelationMapper.selectProcessIdsByLabelId(labelId));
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
            wrapper.in(ProcessManaged::getId, matched);
        }
        // 监听端口筛选 (2026-11-10): listening_ports JSON 列 (V11) 底层三态 — NULL=未采集,
        // []=确认无监听, 对象数组=有监听; 非运行行端口被 clearIdentity 清成 NULL.
        // UI 口径合并 (2026-11-10): NULL 与 [] 对用户统一显示「未知」, 筛选不再区分 —
        // ANY=有监听 (JSON_LENGTH > 0, NULL 行自动不命中);
        // NONE=未知(未监听) = ACTIVE 且 NULL 或 [] (与列显示一致, 非运行行显示「-」不参与);
        // EQ 用 JSON_EXTRACT($[*].port) + JSON_CONTAINS — 走 {0} 预编译占位 (apply 编译
        // 为 #{}, 合规禁 ${} 红线); 端口数据无索引, JSON 函数全表扫在纳管表量级下可接受.
        if (portFilter == PortFilterMode.ANY) {
            wrapper.apply("JSON_LENGTH(listening_ports) > 0");
        } else if (portFilter == PortFilterMode.NONE) {
            wrapper.eq(ProcessManaged::getBusinessState, ProcessBusinessState.ACTIVE)
                    .and(w -> w.isNull(ProcessManaged::getListeningPortsJson)
                            .or().apply("JSON_LENGTH(listening_ports) = 0"));
        } else if (portFilter == PortFilterMode.EQ) {
            if (port == null || port < 1 || port > 65535) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR, "端口号需在 1-65535 之间");
            }
            wrapper.apply("JSON_CONTAINS(JSON_EXTRACT(listening_ports, '$[*].port'), {0})",
                    String.valueOf(port));
        }
        // 排序 (2026-10-27): 语义键白名单 — orderBy=uptime 按「已运行」时长排序,
        // 其余/缺省一律维持默认 update_time DESC (存量行为不变).
        // 刻意不走 query.toMybatisPage(): 它会把客户端原始串转成 Page.orders 追加进
        // ORDER BY (注入面 + 列名耦合), 这里 Page 不携带任何客户端数据.
        Page<ProcessManaged> mpPage = new Page<>(query.current(), query.size());
        if ("uptime".equals(query.orderBy())) {
            // 已运行时长 = now - process_start_time (同一查询内 now 相同, 时长序=启动时刻反序):
            // asc=true  → 时长升序(刚启动在前) → start_time DESC
            // asc=false → 时长降序(最久在前)  → start_time ASC — 方向刻意反转, 改前想清楚
            boolean durationAsc = Boolean.TRUE.equals(query.asc());
            // v3 身份不变量: 仅 ACTIVE 有 process_start_time, 其余业务态为 NULL (页面显示 "-").
            // ISNULL(process_start_time) 布尔键让有值(0)在前/NULL(1)在后 → 非运行中行
            // 两个方向都垫底; 不加这键的话「最久在前」方向会被 MySQL 的 NULL-first
            // 把 "-" 行顶到列表头.
            // 实现走 wrapper.last() 整段直写 ORDER BY 而非 Page.orders/Lambda wrapper:
            // ① Page.orders 经分页拦截器 JSqlParser 反序列化, 含空格的表达式会被撕碎
            //   (实测 "process_start_time IS NULL" → "process_start_timeISNULL" SQL 报错);
            // ② LambdaQueryWrapper 只收 lambda 列, 装不下布尔表达式.
            // last() 段是常量模板 + 白名单方向, 不含任何用户输入 — 与「禁止 ${}」同源的零注入约束.
            wrapper.last("ORDER BY ISNULL(process_start_time), process_start_time "
                    + (durationAsc ? "DESC" : "ASC") + ", id");
        } else {
            wrapper.orderByDesc(ProcessManaged::getUpdateTime);
        }
        Page<ProcessManaged> page = page(mpPage, wrapper);
        return PageResult.of(page);
    }

    // ============== 同步 SSH 操作 (test-patterns / confirm-bind) ==============

    @Override
    public List<ProcessCandidateVO> testPatterns(String id, ProcessPatternSpec spec) {
        ProcessManaged entity = getById(id);
        // SSH 跑匹配 (内部校验 host/account/密码/解析候选)
        List<ProcessCandidate> raw = patternMatcher.match(entity.getHostId(), entity.getAccountId(), spec);
        return raw.stream().map(ProcessManagedServiceImpl::toCandidateVO).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged updateMatchPatterns(String id, ProcessPatternSpec spec) {
        ProcessManaged existing = getById(id);

        // 1. 结构校验 (纯本地, 恒错配置直接拒绝): 包含非空 / 包含∩排除为空 / cwd 绝对路径
        validatePatternSpec(spec);

        // 2. 序列化三列 (excludes 空 → null 清空; cwdPattern 已在 spec.of 归一化)
        String includesJson = JsonUtils.toJson(spec.includes());
        validateMatchPatternsJson(includesJson);
        String excludesJson = spec.excludes().isEmpty() ? null : JsonUtils.toJson(spec.excludes());

        // 3. 服务端再匹: 只记录候选数, 不拦截 (v2, 2026-09-22 放开 =1 硬门槛) —
        //    支持分步迭代保存 (中间态常 ≠1) 与进程停机时修改 (候选=0 也存得了);
        //    唯一性守门在消费点 (confirm-bind / 探活 / 启动预匹配), 保存时点的 =1 只是快照.
        //    SSH 失败仍抛异常 → 事务回滚不落库 (连不上机器不该改它的特征).
        //    ACTIVE 态后果提示由前端确认弹窗承担 (分级文案, 后端不拦).
        List<ProcessCandidate> candidates = patternMatcher.match(
                existing.getHostId(), existing.getAccountId(), spec);

        // 4. 落库: 三列特征 + 审计 last_match_count (真实快照数, 0/1/N 都有信息量);
        //    不打断运行中进程 (SPEC #18)
        existing.setMatchPatternsJson(includesJson);
        existing.setExcludePatternsJson(excludesJson);
        existing.setCwdPattern(spec.cwdPattern());
        existing.setLastMatchCount(candidates.size());
        // existing 已是 DB 加载对象, version 自动是 DB 当前值, updateById 乐观锁生效
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConfirmBindResult confirmBind(String id) {
        ProcessManaged entity = getById(id);
        // v3 强绑扩展 (2026-09-09): 状态不限 — 追踪彻底乱 (FAILED/UNTRACKED 等) 后用户
        // 通过特征匹配兜底恢复追踪; ACTIVE 态按命中 PID 分流 (幂等 no-op / 换绑)

        // 1. 用现有三组特征跑服务端再匹 (v2: 统一从 entity 组装 spec, 含排除/工作目录)
        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(entity);
        if (spec.includes().isEmpty()) {
            // 理论不会发生: matchPatterns create 时已校验非空
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_EMPTY);
        }
        List<ProcessCandidate> candidates = patternMatcher.match(
                entity.getHostId(), entity.getAccountId(), spec);

        // 2. 候选 != 1 拒绝 (业务流程见 SPEC §1.3 #7)
        if (candidates.size() != 1) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_CONFIRM_BIND_REJECTED,
                    "特征匹配到 " + candidates.size()
                            + " 个进程，无法确认唯一接管目标（需且仅需 1 个）。请在「特征匹配」中调整特征后重试。");
        }

        ProcessCandidate winner = candidates.get(0);
        Integer oldPid = entity.getMainPid();
        ProcessBusinessState state = entity.getBusinessState();

        // 3. ACTIVE 幂等短路: 特征命中的就是当前追踪进程 → no-op 不落库
        //    (对齐探活 ALIVE 不落库防刷屏; 前端已在测试结果层预判, 此处兜"测试后 PID 恰好变化"的竞态窗口)
        //    取舍: 只比 PID 不比 start_time — PID 被系统复用的极端场景会误判"同一进程",
        //    但测试→绑定窗口仅数秒, 且特征命中 + PID 相同的组合下 PID 复用概率可忽略, 不值得引入
        //    "已存身份可能为 null"的比对复杂度
        if (state == ProcessBusinessState.ACTIVE && oldPid != null && oldPid.equals(winner.pid())) {
            return new ConfirmBindResult(entity, true,
                    "特征匹配命中的进程 (PID=" + winner.pid() + ") 就是当前正在追踪的进程，无需重新绑定。");
        }

        // 4. 绑定: 写 PID + 身份重建 (先清后填) + 计数清零 → ACTIVE
        boolean isFirstBind = (oldPid == null);
        entity.setMainPid(winner.pid());
        // 绑定后读 /proc 权威身份 (readlink cwd + start_time + cmdline + 监听端口) —
        // ps 的 cwd 列在部分系统 (CentOS procps) 显示 '-' 不可靠, start_time 必须走 stat;
        // 读取失败不阻塞绑定 (身份字段留 null, 下一轮探活 ALIVE 全量刷新补齐)
        ProcessCandidate.Meta meta = null;
        try {
            meta = patternMatcher.readProcMeta(
                    entity.getHostId(), entity.getAccountId(), winner.pid());
        } catch (Exception e) {
            log.warn("[confirmBind] 读 /proc 身份失败, 身份字段降级用候选值: {}", e.getMessage());
        }
        // v3 不变量: 绑定 = 身份重建 — 先清后填, 身份只描述当前 main_pid (读不到的字段=null,
        // 决不残留上一任进程的值, 否则下一轮探活按 start_time 比对必判漂移)
        clearProcessIdentity(entity);
        fillIdentity(entity, winner, meta);
        entity.setBusinessState(ProcessBusinessState.ACTIVE);
        // code 按 main_pid 原值分派, 不新增枚举 — v3 后非 ACTIVE 态 main_pid 必为 null,
        // BIND_REBIND 仅剩 "ACTIVE 换绑 / FAILED 残留 PID 恢复" 场景, 字面语义吻合
        entity.setLastChangeCode(isFirstBind ? LastChangeCode.BIND_FIRST : LastChangeCode.BIND_REBIND);
        // v3: 手动绑定是新生命周期起点 → 漂移重绑计数清零 (强绑 = 从零追踪一个进程,
        // 不计自动漂移重绑; 只有探活自动重绑 BIND_REBIND_DRIFT 才 ++)
        entity.setLastRestartAt(null);
        entity.setLastRestartCount(0);
        // 强绑 = 平台没有亲手拉起该进程, 启动方式未知 → 调试标记置 null (非平台启动语义)
        entity.setDebugRunning(null);
        entity.setLastChangeMessage(buildConfirmBindMessage(state, isFirstBind, oldPid, winner));
        updateById(entity);
        return new ConfirmBindResult(entity, false, entity.getLastChangeMessage());
    }

    /**
     * confirm-bind 结果文案 (v3 强绑, 用户视角三要素: 绑定了谁 / 进了什么状态 / 身份与计数如何).
     * <p>
     * 场景分派 (code 相应地: 恢复与换绑 = BIND_REBIND, 其余 = BIND_FIRST):
     * <ul>
     *     <li>FAILED/STOPPED/UNTRACKED 恢复 (优先判定, 无论命中 PID 与残留记录是否一致):
     *     "恢复追踪" — 用户心智是"进程实际还在, 平台重新接管", 而非普通启动;
     *     命中 PID 与残留记录不同时补一句身份已按新进程重建</li>
     *     <li>ACTIVE 换绑 (PID 变更): 强调"改绑 + 身份已更新 + 计数已重置" — 用户应知道
     *     这提前完成了探活本会自动做的重绑, 且不占漂移重绑计数</li>
     *     <li>DRAFT/READY 常规绑定: 简洁陈述绑定结果</li>
     * </ul>
     * <p>
     * 分支顺序注意: 恢复分支必须在换绑分支之前 — 非ACTIVE残留PID + 命中不同PID 属于"恢复",
     * 用户心智不是"改绑" (V14 回填后正常不会出现, 此处按存量残留兜底).
     */
    private static String buildConfirmBindMessage(ProcessBusinessState state, boolean isFirstBind,
                                                  Integer oldPid, ProcessCandidate winner) {
        Integer pid = winner.pid();
        if (state == ProcessBusinessState.FAILED || state == ProcessBusinessState.STOPPED
                || state == ProcessBusinessState.UNTRACKED) {
            String pidHint;
            if (!isFirstBind && oldPid != null && !pid.equals(oldPid)) {
                pidHint = "（原绑定记录为 PID=" + oldPid + "，已按新进程重建身份）";
            } else if (!isFirstBind && oldPid != null) {
                pidHint = "（与原绑定记录的 PID 一致）";
            } else {
                pidHint = "";
            }
            return "已绑定进程 (PID=" + pid + ")" + pidHint + "，恢复追踪并进入运行状态。";
        }
        if (state == ProcessBusinessState.ACTIVE && !isFirstBind && oldPid != null
                && !pid.equals(oldPid)) {
            return "已改绑追踪目标：追踪进程由 PID=" + oldPid + " 变更为 PID=" + pid
                    + "，进程身份已按新进程刷新，漂移重绑计数已重置。";
        }
        return "已绑定进程 (PID=" + pid + ")，进入运行状态。";
    }

    /**
     * 统一填充进程身份字段 (绑定 PID / start 候选=1 / 探活漂移重绑 后调用).
     * <ul>
     *     <li>{@code user}: ps user 列 (可靠)</li>
     *     <li>{@code cwd}: 优先 /proc 权威 (meta.cwd, 其次 winner.realCwd),
     *     避免 ps 的 {@code '-'} 污染; 两者都无 → 保留原值</li>
     *     <li>{@code startTime / pinnedCmdline}: /proc meta (readProcMeta)</li>
     *     <li>{@code listeningPorts}: meta 采集的监听端口, 序列化 JSON 写入 (仅展示, 不参与判定)</li>
     * </ul>
     * null 不覆盖已有值 (端口 null = 未采集/未知, 保留旧快照).
     * <p>
     * v3 (2026-09-09) 前置约定: 调用方须保证进入时身份字段为 null (进入 ACTIVE 前
     * {@link #clearProcessIdentity} 先行清空) — "null 不覆盖"才不会残留上一任进程的身份.
     */
    private static void fillIdentity(ProcessManaged existing, ProcessCandidate winner,
                                     ProcessCandidate.Meta meta) {
        if (winner == null) return;
        if (winner.user() != null) existing.setProcessUser(winner.user());
        String realCwd = (meta != null && meta.cwd() != null)
                ? meta.cwd()
                : winner.realCwd();
        if (realCwd != null && !"-".equals(realCwd) && !"?".equals(realCwd)) {
            existing.setProcessCwd(realCwd);
        }
        if (meta != null) {
            if (meta.startTime() != null) existing.setProcessStartTime(meta.startTime());
            if (meta.pinnedCmdline() != null) existing.setPinnedCmdline(meta.pinnedCmdline());
            // 端口三态: null (未知) 不覆盖; 空列表 → "[]" (无监听); 非空 → "[8080,...]"
            if (meta.listeningPorts() != null) {
                existing.setListeningPortsJson(JsonUtils.toJson(meta.listeningPorts()));
            }
        }
    }

    /**
     * 清空 5 个进程身份字段 (v3 不变量, 2026-09-09).
     * <p>
     * 不变量: <strong>只有 ACTIVE (运行中) 才持有进程身份</strong> — 身份字段描述的是
     * "当前 main_pid 指向的进程", 进程不存在 (STOPPED/FAILED/UNTRACKED/DRAFT/READY) 时
     * 保留旧值只会造成"上一任进程的幽灵身份", 让下一轮探活身份比对误判漂移.
     * <p>
     * 字段策略均已 ALWAYS (实体层), setNull 可正常落库.
     * 不含 mainPid 与漂移重绑计数 — 由各 apply 方法按自身语义单独处理.
     */
    private static void clearProcessIdentity(ProcessManaged entity) {
        entity.setProcessUser(null);
        entity.setProcessCwd(null);
        entity.setProcessStartTime(null);
        entity.setPinnedCmdline(null);
        entity.setListeningPortsJson(null);
    }

    /**
     * 清空身份字段 + 漂移重绑计数 — "离开 ACTIVE" 的完整出口.
     * <p>
     * 计数语义 (v3): {@code last_restart_count} 只反映<strong>当前进程任期</strong>内的
     * 探活自动重绑次数, 进程不存在时归零; 新进程绑定 (start/restart/confirm-bind)
     * 同样从零起算. 手动停止后不保留上一轮计数 (2026-09-09 拍板).
     */
    private static void clearIdentity(ProcessManaged entity) {
        clearProcessIdentity(entity);
        entity.setLastRestartAt(null);
        entity.setLastRestartCount(0);
        // 调试启动标记属于"当前进程任期" — 离开 ACTIVE 一并清空 (与身份同生死)
        entity.setDebugRunning(null);
    }

    private static ProcessCandidateVO toCandidateVO(ProcessCandidate c) {
        return new ProcessCandidateVO(
                c.pid(), c.ppid(), c.user(), c.cwd(), c.realCwd(),
                c.startTime(), c.etime(), c.cmdline(), c.listeningPorts()
        );
    }

    // ============== 异步启停 ResultHandler 写库入口 (范式 A) ==============

    /**
     * apply 方法的通用模式:
     * <ol>
     *     <li>getById → existing (含 version 乐观锁)</li>
     *     <li>改业务态字段</li>
     *     <li>updateById(existing) — MyBatis-Plus 自动 +1 version + WHERE version = oldValue</li>
     * </ol>
     * 全部带 {@code @Transactional(rollbackFor = Exception.class)}.
     */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStartResult(String id, int matchCount, ProcessBusinessState newState,
                                           LastChangeCode code, String message,
                                           ProcessCandidate winner, ProcessCandidate.Meta meta) {
        ProcessManaged existing = getById(id);
        existing.setBusinessState(newState);
        existing.setLastMatchCount(matchCount);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        // v3 不变量: start/restart 落到 READY/DRAFT/FAILED 都不是运行态 →
        // main_pid 必为 null (实体约束, restart 从 ACTIVE 入口进来时残留旧值在此清掉) +
        // 身份全清 — 不写 fillIdentity (确认绑定页展示的是实时候选列表, 不消费库里的身份字段)
        existing.setMainPid(null);
        clearIdentity(existing);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStartAutoBind(String id, int matchCount, LastChangeCode code, String message,
                                             ProcessCandidate winner, ProcessCandidate.Meta meta,
                                             boolean debugStart) {
        ProcessManaged existing = getById(id);
        // v2: 启动命令已执行后命中唯一候选 → 自动绑定 PID → ACTIVE (运行态), 无需用户再确认
        existing.setBusinessState(ProcessBusinessState.ACTIVE);
        // v3 不变量: 进入 ACTIVE = 身份重建 — 先清后填, 读不到的字段=null (上一任进程的
        // 身份已在离开 ACTIVE 时清掉, 此处再清一次兜底未来新增路径); winner==null 时
        // 身份保持 null, 下一轮探活走 "start_time 缺失 → 降级 user → 保守健康" 安全链
        clearProcessIdentity(existing);
        if (winner != null) {
            existing.setMainPid(winner.pid());
            // 身份字段刷新 (winner + /proc meta; cwd 优先 /proc 权威)
            fillIdentity(existing, winner, meta);
        }
        // 调试启动标记按本次启动模式写入 (2026-09-10) — true 时前端展示 DEBUG 徽标 + banner
        existing.setDebugRunning(debugStart);
        existing.setLastMatchCount(matchCount);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        // v3: 新生命周期起点 → 漂移重绑计数清零 (count 只反映当前进程任期内的自动重绑次数;
        // v2 是"不计"而非"清零", 导致 count 变成历史累计 — 2026-09-09 修正)
        existing.setLastRestartAt(null);
        existing.setLastRestartCount(0);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStartFailure(String id, int matchCount, LastChangeCode code, String message) {
        ProcessManaged existing = getById(id);
        existing.setBusinessState(ProcessBusinessState.FAILED);
        existing.setLastMatchCount(matchCount);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        // v3 不变量: FAILED 非运行态, 身份 + 计数全清 (main_pid 由入口态保证已为 null)
        clearIdentity(existing);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStopResult(String id, LastChangeCode code, String message) {
        ProcessManaged existing = getById(id);
        existing.setBusinessState(ProcessBusinessState.STOPPED);
        // 进程已死: 清空 PID (实体约束 STOPPED 必 null) +
        // v3 不变量: 身份 + 漂移重绑计数全清 (身份只描述当前 main_pid, 进程不在即无身份;
        // v2 的"保留作上次运行快照"语义已废弃 — 残留身份会让探活身份比对误判漂移)
        existing.setMainPid(null);
        clearIdentity(existing);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStopVerifiedFailed(String id, int matchCount, LastChangeCode code,
                                                  String message, Integer newPid,
                                                  ProcessCandidate winner, ProcessCandidate.Meta meta) {
        ProcessManaged existing = getById(id);
        // 停止未生效: 进程仍存活 (可能被 systemctl/守护进程拉起) — 保持 ACTIVE, 不标 STOPPED
        existing.setBusinessState(ProcessBusinessState.ACTIVE);
        // 候选唯一时更新为新 PID (探活身份比对对齐); 候选≠1 保留旧值, 由探活漂移检测兜底
        if (newPid != null) {
            existing.setMainPid(newPid);
            // v3 不变量 (2026-09-09 修正): ACTIVE 内换绑新 PID, 身份必须跟着重建 —
            // 旧进程身份残留 + 新 PID 会让下一轮探活 100% 判漂移 (假重绑).
            // 对齐探活漂移重绑: 先清后填, winner/meta 由 op 侧观察期命中 REBIND 时带回
            // (probe 已读 /proc, 数据现成); winner/meta 缺席 (验证异常等) 时身份留 null,
            // 下一轮探活 ALIVE 全量刷新补齐 (start_time/user 缺失走降级安全链, 不会误判)
            clearProcessIdentity(existing);
            fillIdentity(existing, winner, meta);
        }
        existing.setLastMatchCount(matchCount);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyStopFailure(String id, LastChangeCode code, String message) {
        ProcessManaged existing = getById(id);
        existing.setBusinessState(ProcessBusinessState.FAILED);
        // STOP_TIMEOUT/STOP_EXEC_FAILED 时不动 main_pid (进程可能仍存活) —
        // 但状态已是 FAILED (非运行态), v3 不变量: 身份 + 计数全清
        clearIdentity(existing);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyRestartResult(String id, int matchCount, ProcessBusinessState newState,
                                             LastChangeCode code, String message,
                                             ProcessCandidate winner, ProcessCandidate.Meta meta) {
        // restart 成功: 走与 start 成功相同的写库路径 (业务态由 start 决定)
        return applyStartResult(id, matchCount, newState, code, message, winner, meta);
    }

    // v4 (2026-10-26): applyRestartFailure 移除 — 双 outcome 后 stop 阶段中止走
    // applyStopFailure (FAILED + 保留 main_pid, 与 processStop 同语义), 不再落 STOPPED.

    // ============== 探活 apply (v2, SPEC §10.2) ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyHealthCheckAlive(String id, ProcessCandidate.Meta meta, String message) {
        ProcessManaged existing = getById(id);
        // 最近探活时刻 (2026-09-10): 拿到 ALIVE 结论即刷新 — 手动与定时探活共用本方法
        existing.setLastHealthCheckAt(Instant.now());
        // 保持 ACTIVE, 不覆盖 last_change_code/message (探活正常不算状态变更, 避免刷屏)
        // 身份字段全量刷新: 探活是进程活着时读 /proc 的最佳时机 —
        // 修复历史 '-' cwd / 缺失 start_time (此后身份比对有据可比);
        // 值与库一致则跳过对应字段 (避免无意义刷新); 探活时刻必然变化 → 每次探活都落库
        // (对齐 systemd lastSyncAt 语义, version 随探活推进属预期行为)
        boolean changed = true;
        if (meta != null) {
            // startTime 容差比对 (now - etimes 有 ±1s 取整抖动, 见 ProcStartTime)
            if (meta.startTime() != null
                    && (existing.getProcessStartTime() == null
                    || Math.abs(existing.getProcessStartTime().getEpochSecond()
                            - meta.startTime().getEpochSecond())
                    > ProcStartTime.START_TIME_TOLERANCE_SECONDS)) {
                existing.setProcessStartTime(meta.startTime());
                changed = true;
            }
            if (meta.user() != null && !meta.user().equals(existing.getProcessUser())) {
                existing.setProcessUser(meta.user());
                changed = true;
            }
            if (meta.cwd() != null && !meta.cwd().equals(existing.getProcessCwd())) {
                existing.setProcessCwd(meta.cwd());
                changed = true;
            }
            if (meta.pinnedCmdline() != null && !meta.pinnedCmdline().equals(existing.getPinnedCmdline())) {
                existing.setPinnedCmdline(meta.pinnedCmdline());
                changed = true;
            }
            // 监听端口 (仅展示): JSON 字符串比对, 避免探活高频空更新 + version 无意义 +1
            if (meta.listeningPorts() != null) {
                String portsJson = JsonUtils.toJson(meta.listeningPorts());
                if (!portsJson.equals(existing.getListeningPortsJson())) {
                    existing.setListeningPortsJson(portsJson);
                    changed = true;
                }
            }
        }
        if (changed) {
            updateById(existing);
        } else {
            log.debug("[healthCheck] ALIVE 身份字段与库一致, 跳过落库: id={}", id);
        }
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyHealthCheckRebind(String id, ProcessCandidate winner,
                                                 ProcessCandidate.Meta meta, String message) {
        ProcessManaged existing = getById(id);
        // 探活漂移自动重绑: PID 死 + 候选=1 → 绑新 PID, 保持 ACTIVE (SPEC §10.2)
        existing.setBusinessState(ProcessBusinessState.ACTIVE);
        // 最近探活时刻 (2026-09-10): 拿到 REBIND 结论即刷新 (不碰 debug_running —
        // 新进程由守护拉起, 启动方式归属模糊, 保守保留调试提醒)
        existing.setLastHealthCheckAt(Instant.now());
        existing.setMainPid(winner.pid());
        existing.setLastMatchCount(1);
        existing.setLastChangeCode(LastChangeCode.BIND_REBIND_DRIFT);
        existing.setLastChangeMessage(clipMessage(message));
        // v3 不变量 (2026-09-09 修正): 换绑新进程 = 身份整体重建 — 先清后填.
        // 旧进程身份残留 (尤其 start_time) + 新 PID 会让下一轮探活假漂移;
        // meta 读取失败的字段落 null, 下一轮探活 ALIVE 全量刷新补齐
        clearProcessIdentity(existing);
        fillIdentity(existing, winner, meta);
        // 重启审计: 当前进程任期内的自动重绑 — count 在上一任清零基础上 ++
        existing.setLastRestartAt(Instant.now());
        existing.setLastRestartCount((existing.getLastRestartCount() == null ? 0
                : existing.getLastRestartCount()) + 1);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyHealthCheckFailed(String id, int matchCount,
                                                 LastChangeCode code, String message) {
        ProcessManaged existing = getById(id);
        // 最近探活时刻 (2026-09-10): 进程死亡也是探测的成功答案 — FAILED/DRIFT_MULTI 同样刷新
        existing.setLastHealthCheckAt(Instant.now());
        // PID 死 + 候选=0 → FAILED (PROCESS_DIED); 候选=N → UNTRACKED (PROCESS_DRIFT_MULTI,
        // 漂移检测: 曾经 ACTIVE 追踪丢失, 语义区别于 DRAFT, 转移与 DRAFT 一致)
        existing.setBusinessState(code == LastChangeCode.PROCESS_DRIFT_MULTI
                ? ProcessBusinessState.UNTRACKED : ProcessBusinessState.FAILED);
        existing.setLastMatchCount(matchCount);
        existing.setLastChangeCode(code);
        existing.setLastChangeMessage(clipMessage(message));
        // 进程已死: 清 main_pid (实体约束) + v3 不变量: 身份 + 计数全清
        existing.setMainPid(null);
        clearIdentity(existing);
        updateById(existing);
        return existing;
    }

    // ============== 批量绑定 apply (processBindBatch, 2026-10-27) ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyBatchBindOk(String id, ProcessCandidate winner,
                                           ProcessCandidate.Meta meta, String message) {
        ProcessManaged existing = getById(id);
        // 绑定 = 身份重建 — 先清后填 + 计数清零 (对齐 confirmBind §4 的落库语义;
        // 批量候选态门保证进入时非 ACTIVE, main_pid 残留场景按首绑/再绑分派)
        Integer oldPid = existing.getMainPid();
        boolean isFirstBind = (oldPid == null);
        ProcessBusinessState state = existing.getBusinessState();
        clearProcessIdentity(existing);
        existing.setMainPid(winner.pid());
        fillIdentity(existing, winner, meta);
        existing.setBusinessState(ProcessBusinessState.ACTIVE);
        existing.setLastMatchCount(1);
        existing.setLastChangeCode(isFirstBind ? LastChangeCode.BIND_FIRST : LastChangeCode.BIND_REBIND);
        existing.setLastRestartAt(null);
        existing.setLastRestartCount(0);
        // 批量绑定 = 平台没有亲手拉起该进程, 启动方式未知 → 调试标记置 null (非平台启动语义)
        existing.setDebugRunning(null);
        existing.setLastChangeMessage(clipMessage(message != null
                ? message : buildConfirmBindMessage(state, isFirstBind, oldPid, winner)));
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessManaged applyBatchBindMiss(String id, int matchCount) {
        ProcessManaged existing = getById(id);
        // 未落定 (候选=N / 候选=0): 不落业务态只回填 last_match_count (真实快照数) —
        // 与 updateMatchPatterns "只回填不拦截"口径一致; 失败原因在 process_op_item 行上
        existing.setLastMatchCount(matchCount);
        updateById(existing);
        return existing;
    }

    // ============== 手动探活 (同步端点, v2) ==============

    @Override
    public ProcessHealthCheckResult healthCheck(String id) {
        ProcessManaged entity = getById(id);
        // 自建连接跑探活 (kill -0 + 身份比对 + 特征匹配), 与异步 op 同一套 ProcessHealthChecker
        ProcessHealthChecker.HealthCheckOutcome outcome = healthChecker.probe(entity);

        ProcessManaged updated;
        switch (outcome.status()) {
            case ALIVE -> updated = applyHealthCheckAlive(id, outcome.meta(), outcome.message());
            case REBIND -> updated = applyHealthCheckRebind(id, outcome.winner(),
                    outcome.meta(), outcome.message());
            case FAILED -> updated = applyHealthCheckFailed(id, outcome.matchCount(),
                    LastChangeCode.PROCESS_DIED, outcome.message());
            case DRIFT_MULTI -> updated = applyHealthCheckFailed(id, outcome.matchCount(),
                    LastChangeCode.PROCESS_DRIFT_MULTI, outcome.message());
            default -> updated = entity;  // SKIPPED 不落库
        }
        return new ProcessHealthCheckResult(updated, outcome.status(), outcome.message());
    }

    // ============== 私有校验 ==============

    /**
     * last_change_message 列是 varchar(255) — 错误消息可能含完整命令 (e.g. exec 失败时带
     * exec_start), 统一截断到 250 字符防 Data too long 写库失败 (v1 实测踩坑).
     */
    private static final int MAX_CHANGE_MESSAGE = 250;

    private static String clipMessage(String message) {
        if (message == null) return null;
        return message.length() <= MAX_CHANGE_MESSAGE
                ? message
                : message.substring(0, MAX_CHANGE_MESSAGE) + "...";
    }

    /**
     * 校验 deploy_path 不含空格 / shell 元字符 (SPEC §3.2 + §6.1).
     * <p>
     * deploy_path 在路径 1 (单行无元字符) 直接拼到 {@code cd <deployPath> && setsid <execStart>},
     * 启动时不做 shellQuote, 所以必须"自证安全" — 黑名单兜底.
     */
    private static void validateDeployPath(String deployPath) {
        if (deployPath == null || deployPath.isBlank()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID,
                    "部署路径不能为空");
        }
        if (DEPLOY_PATH_INVALID.matcher(deployPath).find()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID,
                    "部署路径含空格或 shell 元字符: " + deployPath);
        }
    }

    /**
     * deploy_path 归一化 (V31): 剥尾部 '/' (含连续多根), 根目录 "/" 保留 —
     * {@code /a/b/} 与 {@code /a/b} 是同一个物理目录, 身份必须收敛到同一串,
     * 否则原串唯一的 {@code uk_host_account_deploy_path} 与 create 前置查重都拦不住
     * "同一物理目录注册两个实例" (大小写差异反而被 ci collation 拦, 唯尾斜杠是洞)。
     * <p>
     * 只在 create 入口调用 (查重之前) — 存量带斜杠的行不动 (不可变原则),
     * 靠删除重建自然收敛; null 原样返回交给 {@link #validateDeployPath} 报"不能为空"。
     */
    private static String normalizeDeployPath(String deployPath) {
        if (deployPath == null) {
            return null;
        }
        int end = deployPath.length();
        while (end > 1 && deployPath.charAt(end - 1) == '/') {
            end--;
        }
        return deployPath.substring(0, end);
    }

    /**
     * 校验 match_patterns JSON 非空 (至少 1 个特征, SPEC §3.4 — 没有特征没法发现 PID).
     * <p>
     * 仅校验 JSON 数组非空, 不校验每条特征内容 (允许空字符串特征, 由 ps/grep 自行处理;
     * 空特征会匹配所有进程, 真实场景中 UI 会拒掉).
     */
    private static void validateMatchPatternsJson(String matchPatternsJson) {
        if (matchPatternsJson == null || matchPatternsJson.isBlank()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_EMPTY,
                    "特征 JSON 不能为空");
        }
        List<String> patterns = JsonUtils.fromJson(matchPatternsJson, STRING_LIST_TYPE);
        if (patterns == null || patterns.isEmpty()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_EMPTY,
                    "特征数组不能为空");
        }
    }

    /**
     * 创建入口的特征归一化 (v2.3): 允许无特征草稿 —
     * {@code null} / 空白 / 空数组 一律归一化为 {@code null} (库里不落 "[]");
     * 非空时仍走结构校验 (非法 JSON / 非字符串项直接拒).
     */
    private static void normalizeCreatePatterns(ProcessManaged entity) {
        String includesJson = entity.getMatchPatternsJson();
        if (includesJson == null || includesJson.isBlank()) {
            entity.setMatchPatternsJson(null);
            return;
        }
        List<String> parsed = JsonUtils.fromJson(includesJson, STRING_LIST_TYPE);
        if (parsed == null || parsed.isEmpty()) {
            entity.setMatchPatternsJson(null);
            return;
        }
        validateMatchPatternsJson(includesJson);
    }

    /**
     * 三组特征的结构校验 (v2, 纯本地恒错配置直接拦) — updateMatchPatterns 专用 (强校验):
     * <ul>
     *     <li>包含特征非空 (纯排除/纯目录定义不出唯一进程, 防线不能松)</li>
     *     <li>包含 ∩ 排除 = ∅ — 同一字符串既"必须含"又"必须不含"恒 0 候选, 属配置错误</li>
     *     <li>cwdPattern 必须绝对路径 (以 {@code /} 开头; 长度上限由 DTO {@code @Size} 承担)</li>
     * </ul>
     */
    private static void validatePatternSpec(ProcessPatternSpec spec) {
        if (spec == null || spec.includes() == null || spec.includes().isEmpty()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_EMPTY,
                    "包含特征不能为空");
        }
        validateSpecShape(spec);
    }

    /**
     * 恒错配置校验 (强校验的公共部分) — create (v2.3 弱校验: 允许包含特征为空的草稿) 与
     * updateMatchPatterns (强校验) 共用:
     * <ul>
     *     <li>包含 ∩ 排除 = ∅ — 同一字符串既"必须含"又"必须不含"恒 0 候选, 属配置错误</li>
     *     <li>cwdPattern 必须绝对路径 (以 {@code /} 开头; 长度上限由 DTO {@code @Size} 承担)</li>
     * </ul>
     */
    private static void validateSpecShape(ProcessPatternSpec spec) {
        if (spec == null) {
            return;
        }
        for (String exclude : spec.excludes()) {
            if (spec.includes() != null && spec.includes().contains(exclude)) {
                throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_INVALID,
                        "排除特征 \"" + exclude + "\" 同时出现在包含特征中 — "
                                + "同一内容不可能既必须存在又必须不存在, 请检查是否填错");
            }
        }
        if (spec.cwdPattern() != null && !spec.cwdPattern().startsWith("/")) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_INVALID,
                    "工作目录特征必须为绝对路径 (以 / 开头): " + spec.cwdPattern());
        }
    }
}