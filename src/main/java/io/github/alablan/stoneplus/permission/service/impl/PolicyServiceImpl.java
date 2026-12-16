package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.condition.ConditionCodecEngine;
import io.github.alablan.stoneplus.permission.condition.ConditionNode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.dto.DraftDiffVO;
import io.github.alablan.stoneplus.permission.dto.DraftPolicyLine;
import io.github.alablan.stoneplus.permission.dto.DraftStateVO;
import io.github.alablan.stoneplus.permission.dto.PublishResultVO;
import io.github.alablan.stoneplus.permission.dto.RoleGrantsVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotVO;
import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;
import io.github.alablan.stoneplus.permission.entity.SnapshotKind;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.entity.SysPolicySnapshot;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import io.github.alablan.stoneplus.permission.mapper.SysPolicySnapshotMapper;
import io.github.alablan.stoneplus.permission.service.IPolicyChangeLogService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 策略行服务实现 (Phase 2: 草稿/发布/快照/恢复).
 * <p>
 * 并发模型 (D18 单实例): 草稿/发布/恢复路径共用类内 monitor 互斥,
 * 叠加内容寻址的草稿乐观锁 token (save 携带 expectedToken), 双保险.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class PolicyServiceImpl implements IPolicyService {

    /** 无草稿时的乐观锁 token. */
    private static final String EMPTY_TOKEN = "EMPTY";

    /** v3: ADMIN 通配授权 obj (发布不变量 — 无论草稿内容, 生效集恒含本行). */
    private static final String WILDCARD = "*";

    private final SysPolicyMapper policyMapper;
    private final SysPolicySnapshotMapper snapshotMapper;
    private final IPolicyChangeLogService changeLogService;
    private final CasbinEnforcerHolder enforcerHolder;
    private final IRoleService roleService;
    private final ConditionCodecEngine conditionCodec;

    /** 草稿/发布/恢复互斥锁 (单实例部署, D18). */
    private final Object draftLock = new Object();

    // ============ 基础查询 ============

    @Override
    public List<SysPolicy> listAllPublished() {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED));
    }

    @Override
    public List<SysPolicy> listPublishedP() {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED)
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
    }

    @Override
    public Map<String, List<String>> publishedGrantMapByObj() {
        return listPublishedP().stream().collect(Collectors.groupingBy(
                SysPolicy::getObjCode,
                Collectors.mapping(p -> SysPolicy.roleCodeOf(p.getSubCode()), Collectors.toList())));
    }

    // ============ grants (草稿口径) ============

    @Override
    public RoleGrantsVO getRoleGrants(String roleCode) {
        requireRole(roleCode);
        boolean hasDraft = !listDraftP().isEmpty();
        String status = hasDraft ? SysPolicy.STATUS_DRAFT : SysPolicy.STATUS_PUBLISHED;
        String sub = SysPolicy.roleSubject(roleCode);
        List<String> codes = policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                        .eq(SysPolicy::getPublishStatus, status)
                        .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                        .eq(SysPolicy::getSubCode, sub)
                        .orderByAsc(SysPolicy::getObjCode))
                .stream().map(SysPolicy::getObjCode).toList();
        return new RoleGrantsVO(roleCode, codes, hasDraft, computeInheritedGrants(roleCode));
    }

    /**
     * 继承授权视图 (v3 §0.2): 父链 BFS 闭包, 按父角色 <b>PUBLISHED</b> 口径聚合;
     * 每个权限点标注<b>最近</b>来源角色 (BFS 先访问者赢). r:ADMIN 的通配授权
     * 不参与继承展示 (通配无法逐点展开; 且 ADMIN 不可作为父被继承, 纯防御).
     */
    private List<RoleGrantsVO.InheritedGrant> computeInheritedGrants(String roleCode) {
        if (BuiltinRoles.ADMIN.equals(roleCode)) {
            return List.of();
        }
        String adminSub = SysPolicy.roleSubject(BuiltinRoles.ADMIN);
        // 子→父 邻接表 (仅角色间继承, 排除用户绑定)
        Map<String, List<String>> parentsOf = new LinkedHashMap<>();
        for (SysPolicy g : listPublishedG()) {
            String child = SysPolicy.roleCodeOf(g.getgSubject());
            String parent = SysPolicy.roleCodeOf(g.getgRole());
            if (child != null && parent != null) {
                parentsOf.computeIfAbsent(child, k -> new ArrayList<>()).add(parent);
            }
        }
        // 角色 → 授权点 (PUBLISHED 口径)
        Map<String, Set<String>> grantsByRole = new LinkedHashMap<>();
        for (SysPolicy p : listPublishedP()) {
            String grantor = SysPolicy.roleCodeOf(p.getSubCode());
            if (grantor != null && !BuiltinRoles.ADMIN.equals(grantor) && p.getObjCode() != null) {
                grantsByRole.computeIfAbsent(grantor, k -> new LinkedHashSet<>()).add(p.getObjCode());
            }
        }
        Map<String, String> sourceRole = new LinkedHashMap<>(); // permCode → 最近来源角色
        Set<String> visited = new LinkedHashSet<>();
        visited.add(roleCode);
        visited.add(BuiltinRoles.ADMIN); // ADMIN 通配不展示; 也不再向其上穿
        List<String> queue = new ArrayList<>(parentsOf.getOrDefault(roleCode, List.of()));
        while (!queue.isEmpty()) {
            String current = queue.remove(0);
            if (!visited.add(current)) {
                continue;
            }
            for (String obj : grantsByRole.getOrDefault(current, Set.of())) {
                sourceRole.putIfAbsent(obj, current);
            }
            queue.addAll(parentsOf.getOrDefault(current, List.of()));
        }
        if (sourceRole.isEmpty()) {
            return List.of();
        }
        Map<String, String> nameByCode = roleService.listAll().stream()
                .collect(java.util.stream.Collectors.toMap(v -> v.code(), v -> v.name(), (a, b) -> a));
        return sourceRole.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> new RoleGrantsVO.InheritedGrant(e.getKey(), e.getValue(),
                        nameByCode.getOrDefault(e.getValue(), e.getValue())))
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleGrantsVO updateRoleGrants(String roleCode, List<String> permCodes) {
        requireRole(roleCode);
        // v3: 超管授权不可编辑 (ADMIN 唯一定义 = 种子通配行)
        if (BuiltinRoles.ADMIN.equals(roleCode)) {
            throw new BusinessException(ResultCode.ROLE_ADMIN_GRANTS_IMMUTABLE);
        }
        Set<String> target = new LinkedHashSet<>(permCodes);
        for (String code : target) {
            validatePermCode(code);
        }
        String sub = SysPolicy.roleSubject(roleCode);
        List<String> before;
        List<String> after;
        synchronized (draftLock) {
            ensureDraftLocked();
            before = draftGrantsOf(sub);
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                    .eq(SysPolicy::getSubCode, sub));
            for (String obj : target) {
                policyMapper.insert(newP(sub, obj, SysPolicy.NO_RULE, SysPolicy.EFT_ALLOW, SysPolicy.STATUS_DRAFT));
            }
            after = draftGrantsOf(sub);
        }
        changeLogService.log(PolicyChangeType.GRANT_UPDATE, Map.of(
                "scope", "DRAFT",
                "roleCode", roleCode,
                "before", before,
                "after", after));
        return new RoleGrantsVO(roleCode, after, true, computeInheritedGrants(roleCode));
    }

    // ============ 草稿 ============

    @Override
    public DraftDiffVO draftDiff() {
        List<SysPolicy> drafts = listDraftP();
        if (drafts.isEmpty()) {
            return new DraftDiffVO(false, EMPTY_TOKEN, List.of());
        }
        Map<String, SysPolicy> draftByKey = keyOf(drafts);
        Map<String, SysPolicy> publishedByKey = keyOf(listPublishedP());
        List<DraftDiffVO.Item> items = new ArrayList<>();
        for (Map.Entry<String, SysPolicy> e : draftByKey.entrySet()) {
            SysPolicy pub = publishedByKey.get(e.getKey());
            SysPolicy d = e.getValue();
            if (pub == null) {
                items.add(new DraftDiffVO.Item("ADD", d.getSubCode(), d.getObjCode(), d.getRuleExpr(),
                        conditionOf(d.getConditionJson()), d.getEft()));
            } else if (!sameContent(pub, d)) {
                items.add(new DraftDiffVO.Item("MODIFY", d.getSubCode(), d.getObjCode(), d.getRuleExpr(),
                        conditionOf(d.getConditionJson()), d.getEft()));
            }
        }
        for (Map.Entry<String, SysPolicy> e : publishedByKey.entrySet()) {
            if (!draftByKey.containsKey(e.getKey())) {
                SysPolicy p = e.getValue();
                items.add(new DraftDiffVO.Item("REMOVE", p.getSubCode(), p.getObjCode(), p.getRuleExpr(),
                        conditionOf(p.getConditionJson()), p.getEft()));
            }
        }
        return new DraftDiffVO(true, draftTokenOf(drafts), List.copyOf(items));
    }

    @Override
    public String currentDraftToken() {
        return draftTokenOf(listDraftP());
    }

    @Override
    public List<DraftPolicyLine> listDraftLines() {
        List<SysPolicy> rows = listDraftP();
        if (rows.isEmpty()) {
            rows = listPublishedP(); // 草稿优先, 无草稿回退生效集
        }
        return rows.stream()
                .map(r -> new DraftPolicyLine(SysPolicy.roleCodeOf(r.getSubCode()), r.getObjCode(),
                        r.getRuleExpr(), conditionOf(r.getConditionJson()), r.getEft()))
                .toList();
    }

    /** condition_json 原文 → 语法树对象 (无条件/损坏数据 → null, 不阻断读取). */
    private ConditionNode conditionOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return JsonUtils.fromJson(raw, ConditionNode.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DraftStateVO saveDraft(List<DraftPolicyLine> policies, String expectedToken) {
        if (policies.isEmpty()) {
            throw new BusinessException(ResultCode.POLICY_DRAFT_EMPTY);
        }
        List<DraftPolicyLine> resolved = new ArrayList<>(policies.size());
        for (DraftPolicyLine line : policies) {
            requireRole(line.roleCode());
            // v3: 超管授权不可编辑 — 草稿全网 (整集覆盖) 同样拒写 r:ADMIN 策略行
            if (BuiltinRoles.ADMIN.equals(line.roleCode())) {
                throw new BusinessException(ResultCode.ROLE_ADMIN_GRANTS_IMMUTABLE);
            }
            validatePermCode(line.objCode());
            if (!SysPolicy.EFT_ALLOW.equals(line.eft()) && !SysPolicy.EFT_DENY.equals(line.eft())) {
                throw new BusinessException(ResultCode.POLICY_PERM_CODE_INVALID,
                        "eft 仅支持 allow/deny: " + line.eft());
            }
            // D11 双字段制: 给了语法树就编译覆盖 ruleExpr, 原文 conditionJson 一并保留落库
            if (line.conditionJson() != null) {
                String compiled = conditionCodec.encode(line.conditionJson());
                line = new DraftPolicyLine(line.roleCode(), line.objCode(), compiled,
                        line.conditionJson(), line.eft());
            }
            resolved.add(line);
        }
        List<SysPolicy> drafts;
        synchronized (draftLock) {
            boolean wasEmpty = listDraftP().isEmpty();
            ensureDraftLocked();
            drafts = listDraftP();
            String currentToken = draftTokenOf(drafts);
            // 首次从空草稿保存: 客户端拿 diff 的 EMPTY token 提交, 克隆后视为初版基线允许通过
            boolean firstSaveFromEmpty = wasEmpty && EMPTY_TOKEN.equals(expectedToken);
            if (!firstSaveFromEmpty && !currentToken.equals(expectedToken)) {
                throw new BusinessException(ResultCode.POLICY_DRAFT_CONFLICT,
                        ResultCode.POLICY_DRAFT_CONFLICT.getMessage()
                                + " (期望=" + expectedToken + ", 实际=" + currentToken + ")");
            }
            // 唯一性强校验: canonical 重复拒绝
            Set<String> seen = new LinkedHashSet<>();
            for (DraftPolicyLine line : resolved) {
                if (!seen.add(line.canonical())) {
                    throw new BusinessException(ResultCode.POLICY_DUPLICATE,
                            ResultCode.POLICY_DUPLICATE.getMessage() + ": " + line.canonical());
                }
            }
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
            for (DraftPolicyLine line : resolved) {
                // D11 双字段制: rule_expr=编译产物, condition_json=编辑态原文 (编辑器回显)
                policyMapper.insert(newP(SysPolicy.roleSubject(line.roleCode()),
                        line.objCode(), line.ruleExpr(), line.eft(), SysPolicy.STATUS_DRAFT,
                        line.conditionJson() == null ? null : JsonUtils.toJson(line.conditionJson())));
            }
            drafts = listDraftP();
        }
        return new DraftStateVO(draftTokenOf(drafts), drafts.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DraftStateVO discardDraft() {
        synchronized (draftLock) {
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
        }
        changeLogService.log(PolicyChangeType.GRANT_UPDATE, Map.of("action", "DRAFT_DISCARD"));
        return new DraftStateVO(EMPTY_TOKEN, 0);
    }

    // ============ 发布 / 快照 / 恢复 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PublishResultVO publish() {
        // 兼容重载 (既有测试/调用零改) — 无备注等价调用
        return publish(null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PublishResultVO publish(String remark) {
        String cleanRemark = remark == null || remark.isBlank() ? null : remark;
        List<SysPolicy> drafts;
        Set<String> beforeKeys;
        Set<String> afterKeys;
        Set<String> added = new LinkedHashSet<>();
        Set<String> removed = new LinkedHashSet<>();
        String preSnapId;
        String newSnapId;
        synchronized (draftLock) {
            drafts = listDraftP();
            if (drafts.isEmpty()) {
                throw new BusinessException(ResultCode.POLICY_NO_DRAFT);
            }
            String operator = OperatorUtils.currentUsername();
            List<SysPolicy> oldPublished = listPublishedP();
            beforeKeys = canonicalSet(oldPublished);
            // 1) 发布前自动快照 (checksum 去重; 描述关联叙事"被本次发布替换", PV9)
            preSnapId = createSnapshot("auto-pre-publish-" + Instant.now(),
                    "发布前自动快照 (被 " + operator + " 本次发布替换的旧生效集)", oldPublished, false,
                    SnapshotKind.AUTO_PRE_PUBLISH, operator);
            // 2) 原子全量替换 PUBLISHED p 集 (v3: r:ADMIN 行剔除, 由下方通配不变量统一落)
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
            String adminSub = SysPolicy.roleSubject(BuiltinRoles.ADMIN);
            for (SysPolicy d : drafts) {
                if (adminSub.equals(d.getSubCode())) {
                    continue; // 防御: 理论上 saveDraft 已拒, 老草稿/手工数据兜底
                }
                policyMapper.insert(newP(d.getSubCode(), d.getObjCode(),
                        d.getRuleExpr(), d.getEft(), SysPolicy.STATUS_PUBLISHED,
                        d.getConditionJson()));
            }
            // v3 不变量: 发布无论如何都保证 r:ADMIN 恰为单行通配 ('*', allow)
            insertPIfAbsent(adminSub, WILDCARD);
            // 3) 清空草稿区
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
            // 4) 新快照 is_head (checksum 去重), 本次发布前已清头
            clearHeadFlag();
            List<SysPolicy> newPublished = listPublishedP();
            afterKeys = canonicalSet(newPublished);
            added = new LinkedHashSet<>(afterKeys);
            added.removeAll(beforeKeys);
            removed = new LinkedHashSet<>(beforeKeys);
            removed.removeAll(afterKeys);
            // PV9 语义化命名: 谁 + 多大变更 (时间戳看创建时间列); PV8 备注落 description
            newSnapId = createSnapshot(
                    "发布 " + operator + " +" + added.size() + " −" + removed.size(),
                    cleanRemark != null ? cleanRemark : "发布快照 (当前生效集)",
                    newPublished, true, SnapshotKind.PUBLISH_HEAD, operator);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("prePublishSnapshotId", preSnapId);
        detail.put("publishedCount", afterKeys.size());
        detail.put("added", List.copyOf(added));
        detail.put("removed", List.copyOf(removed));
        // PV8: remark 无条件落审计 (checksum 去重吞新快照行时备注仍在审计留痕)
        detail.put("remark", cleanRemark);
        changeLogService.log(PolicyChangeType.PUBLISH, newSnapId, detail);
        // 5) 提交后 reload (Enforcer 用独立连接读库, 必须在 commit 之后)
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                enforcerHolder.reload();
            }
        });
        return new PublishResultVO(newSnapId, preSnapId, afterKeys.size(),
                List.copyOf(added), List.copyOf(removed));
    }

    @Override
    public List<SnapshotVO> listSnapshots() {
        return snapshotMapper.selectList(new LambdaQueryWrapper<SysPolicySnapshot>()
                        .orderByDesc(SysPolicySnapshot::getCreateTime))
                .stream().map(PolicyServiceImpl::toSnapshotVO)
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SnapshotVO createManualSnapshot(String name, String description) {
        String operator = OperatorUtils.currentUsername();
        // name 缺省自动生成 ("大改前先存档"的人话形态; 时间戳机读串留给创建时间列等价信息)
        String resolvedName = name == null || name.isBlank()
                ? "手动快照 " + operator + " " + Instant.now()
                : name;
        List<SysPolicy> published = listPublishedP();
        String snapshotId = createSnapshot(resolvedName, description, published, false,
                SnapshotKind.MANUAL, operator);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("name", snapshotMapper.selectById(snapshotId).getName());
        detail.put("policyCount", published.size());
        detail.put("note", "手动快照是 PUBLISHED 时刻的存档, 不进入 is_head");
        changeLogService.log(PolicyChangeType.SNAPSHOT_CREATE, snapshotId, detail);
        return toSnapshotVO(snapshotMapper.selectById(snapshotId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SnapshotVO updateSnapshotMeta(String snapshotId, String name, String description) {
        SysPolicySnapshot snapshot = snapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new BusinessException(ResultCode.SNAPSHOT_NOT_FOUND);
        }
        String beforeName = snapshot.getName();
        String beforeDescription = snapshot.getDescription();
        // PV11: 仅元信息可变 (null = 不改), snapshot_data/checksum 全程禁改
        if (name != null) {
            snapshot.setName(name);
        }
        if (description != null) {
            snapshot.setDescription(description);
        }
        snapshotMapper.updateById(snapshot);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("nameBefore", beforeName);
        detail.put("nameAfter", snapshot.getName());
        detail.put("descriptionBefore", beforeDescription);
        detail.put("descriptionAfter", snapshot.getDescription());
        detail.put("note", "仅元信息编辑; snapshot_data/checksum 不可变");
        changeLogService.log(PolicyChangeType.SNAPSHOT_REMARK, snapshotId, detail);
        return toSnapshotVO(snapshot);
    }

    private static SnapshotVO toSnapshotVO(SysPolicySnapshot s) {
        return new SnapshotVO(
                s.getId(), s.getName(), s.getDescription(),
                s.getKind(), s.getOperator(),
                s.getPolicyCount() == null ? 0 : s.getPolicyCount(),
                s.getChecksum(), s.getIsHead() != null && s.getIsHead() == 1,
                s.getCreateTime());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DraftStateVO restoreSnapshot(String snapshotId) {
        SysPolicySnapshot snapshot = snapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new BusinessException(ResultCode.SNAPSHOT_NOT_FOUND);
        }
        List<SnapshotPolicyLine> lines = JsonUtils.fromJson(snapshot.getSnapshotData(),
                new TypeReference<>() {
                });
        if (lines == null) {
            throw new BusinessException(ResultCode.SNAPSHOT_DATA_INVALID);
        }
        // v3: 旧快照中的 r:ADMIN 策略行剔除 (超管授权不可编辑; 发布会重落通配不变量)
        String adminSub = SysPolicy.roleSubject(BuiltinRoles.ADMIN);
        lines = lines.stream().filter(l -> !adminSub.equals(l.subCode())).toList();
        List<SysPolicy> drafts;
        synchronized (draftLock) {
            policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
            for (SnapshotPolicyLine line : lines) {
                policyMapper.insert(newP(line.subCode(), line.objCode(),
                        line.ruleExpr(), line.eft(), SysPolicy.STATUS_DRAFT,
                        line.conditionJson()));
            }
            drafts = listDraftP();
        }
        changeLogService.log(PolicyChangeType.SNAPSHOT_RESTORE, snapshotId, Map.of(
                "restoredCount", lines.size(),
                "note", "已恢复到草稿区, 须人工发布后才生效 (D9)"));
        return new DraftStateVO(draftTokenOf(drafts), drafts.size());
    }

    // ============ 低层幂等原语 ============

    @Override
    public boolean pExists(String subCode, String objCode) {
        return policyMapper.selectCount(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED)
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                .eq(SysPolicy::getSubCode, subCode)
                .eq(SysPolicy::getObjCode, objCode)
                .eq(SysPolicy::getRuleExpr, SysPolicy.NO_RULE)
                .eq(SysPolicy::getEft, SysPolicy.EFT_ALLOW)) > 0;
    }

    @Override
    public SysPolicy insertPIfAbsent(String subCode, String objCode) {
        if (pExists(subCode, objCode)) {
            return null;
        }
        SysPolicy row = newP(subCode, objCode, SysPolicy.NO_RULE, SysPolicy.EFT_ALLOW,
                SysPolicy.STATUS_PUBLISHED);
        policyMapper.insert(row);
        return row;
    }

    @Override
    public boolean gExists(String gSubject, String gRole) {
        return policyMapper.selectCount(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                .eq(SysPolicy::getgSubject, gSubject)
                .eq(SysPolicy::getgRole, gRole)) > 0;
    }

    @Override
    public SysPolicy insertGIfAbsent(String gSubject, String gRole) {
        if (gExists(gSubject, gRole)) {
            return null;
        }
        SysPolicy row = new SysPolicy();
        row.setPolicyType(SysPolicy.TYPE_G);
        row.setRuleExpr(SysPolicy.NO_RULE);
        row.setEft(SysPolicy.EFT_ALLOW);
        row.setgSubject(gSubject);
        row.setgRole(gRole);
        row.setPublishStatus(SysPolicy.STATUS_PUBLISHED); // g 行恒 PUBLISHED (D10)
        policyMapper.insert(row);
        return row;
    }

    @Override
    public int deleteG(String gSubject, String gRole) {
        return policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                .eq(SysPolicy::getgSubject, gSubject)
                .eq(SysPolicy::getgRole, gRole));
    }

    @Override
    public List<String> listGRolesOf(String gSubject) {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                        .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                        .eq(SysPolicy::getgSubject, gSubject)
                        .orderByAsc(SysPolicy::getgRole))
                .stream().map(SysPolicy::getgRole).toList();
    }

    @Override
    public List<SysPolicy> listDraftP() {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P));
    }

    @Override
    public List<SysPolicy> listPublishedG() {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED)
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G));
    }

    // ============ 内部 ============

    /** 首次编辑克隆: 草稿区为空时把 PUBLISHED p 集完整拷入 (幂等; 调用方须在 draftLock 内). */
    private void ensureDraftLocked() {
        if (!listDraftP().isEmpty()) {
            return;
        }
        for (SysPolicy pub : listPublishedP()) {
            policyMapper.insert(newP(pub.getSubCode(), pub.getObjCode(),
                    pub.getRuleExpr(), pub.getEft(), SysPolicy.STATUS_DRAFT,
                    pub.getConditionJson()));
        }
    }

    /** 内容寻址的草稿乐观锁 token (SHA256 over 排序后的 canonical 行 + conditionJson 原文). */
    private String draftTokenOf(List<SysPolicy> drafts) {
        if (drafts.isEmpty()) {
            return EMPTY_TOKEN;
        }
        List<String> lines = drafts.stream()
                .map(r -> canonical(r) + "|" + (r.getConditionJson() == null ? "" : r.getConditionJson()))
                .sorted().toList();
        return sha256Hex(String.join("\n", lines));
    }

    private List<String> draftGrantsOf(String sub) {
        return policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                        .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                        .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                        .eq(SysPolicy::getSubCode, sub)
                        .orderByAsc(SysPolicy::getObjCode))
                .stream().map(SysPolicy::getObjCode).toList();
    }

    /** sub|obj 分组键 (diff 用). */
    private Map<String, SysPolicy> keyOf(List<SysPolicy> rows) {
        Map<String, SysPolicy> map = new LinkedHashMap<>();
        for (SysPolicy row : rows) {
            map.put(row.getSubCode() + "|" + row.getObjCode(), row);
        }
        return map;
    }

    private boolean sameContent(SysPolicy a, SysPolicy b) {
        return canonical(a).equals(canonical(b));
    }

    private String canonical(SysPolicy row) {
        return row.getSubCode() + "|" + row.getObjCode() + "|" + row.getRuleExpr() + "|" + row.getEft();
    }

    private Set<String> canonicalSet(List<SysPolicy> rows) {
        return rows.stream().map(this::canonical).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * 建快照 (checksum 去重): 相同 checksum 已存在时不插新行直接复用 id
     * (需要 head 时把既有行翻成 head).
     * <p>
     * 去重语义: name/description/kind/operator 随"第一次建立该 checksum"冻结,
     * 重复入参文案被静默吸收 (PV8 备注的审计兜底由此而来).
     */
    private String createSnapshot(String name, String description, List<SysPolicy> published,
                                  boolean head, SnapshotKind kind, String operator) {
        List<SnapshotPolicyLine> lines = published.stream()
                .map(p -> new SnapshotPolicyLine(p.getSubCode(), p.getObjCode(), p.getRuleExpr(), p.getEft(),
                        p.getConditionJson()))
                .sorted((a, b) -> a.canonical().compareTo(b.canonical()))
                .toList();
        String data = JsonUtils.toJson(lines);
        String checksum = sha256Hex(lines.stream().map(SnapshotPolicyLine::canonical)
                .collect(Collectors.joining("\n")));
        SysPolicySnapshot existing = snapshotMapper.selectOne(new LambdaQueryWrapper<SysPolicySnapshot>()
                .eq(SysPolicySnapshot::getChecksum, checksum)
                .last("LIMIT 1"));
        if (existing != null) {
            if (head) {
                setHeadFlag(existing.getId());
            }
            return existing.getId();
        }
        SysPolicySnapshot snapshot = new SysPolicySnapshot();
        snapshot.setName(name);
        snapshot.setDescription(description);
        snapshot.setPolicyCount(lines.size());
        snapshot.setSnapshotData(data);
        snapshot.setChecksum(checksum);
        snapshot.setIsHead(0);
        snapshot.setKind(kind.name());
        snapshot.setOperator(operator);
        snapshotMapper.insert(snapshot);
        if (head) {
            setHeadFlag(snapshot.getId());
        }
        return snapshot.getId();
    }

    private void clearHeadFlag() {
        SysPolicySnapshot clear = new SysPolicySnapshot();
        clear.setIsHead(0);
        snapshotMapper.update(clear, new LambdaQueryWrapper<SysPolicySnapshot>()
                .eq(SysPolicySnapshot::getIsHead, 1));
    }

    private void setHeadFlag(String id) {
        SysPolicySnapshot set = new SysPolicySnapshot();
        set.setIsHead(1);
        snapshotMapper.update(set, new LambdaQueryWrapper<SysPolicySnapshot>()
                .eq(SysPolicySnapshot::getId, id));
    }

    private void requireRole(String roleCode) {
        if (!roleService.exists(roleCode)) {
            throw new BusinessException(ResultCode.ROLE_NOT_FOUND);
        }
    }

    /** 权限点编码校验: 目录精确命中, 或 module:* 尾通配 (前缀须为目录中出现的模块段). */
    private void validatePermCode(String code) {
        if (PermissionCatalog.contains(code)) {
            return;
        }
        if (code.endsWith(":*")) {
            String prefix = code.substring(0, code.length() - 2);
            boolean prefixInCatalog = PermissionCatalog.all().stream()
                    .anyMatch(p -> p.code().startsWith(prefix + ":"));
            if (prefixInCatalog) {
                return;
            }
        }
        throw new BusinessException(ResultCode.POLICY_PERM_CODE_INVALID,
                ResultCode.POLICY_PERM_CODE_INVALID.getMessage() + ": " + code);
    }

    private SysPolicy newP(String subCode, String objCode, String ruleExpr, String eft, String status) {
        return newP(subCode, objCode, ruleExpr, eft, status, null);
    }

    /** newP + condition_json 原文 (D11 双字段制; 无条件的行传 null). */
    private SysPolicy newP(String subCode, String objCode, String ruleExpr, String eft, String status,
                           String conditionJson) {
        SysPolicy row = new SysPolicy();
        row.setPolicyType(SysPolicy.TYPE_P);
        row.setSubCode(subCode);
        row.setObjCode(objCode);
        row.setRuleExpr(ruleExpr);
        row.setEft(eft);
        row.setPublishStatus(status);
        row.setConditionJson(conditionJson);
        return row;
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 快照行 (snapshot_data 元素, 不含审计字段; conditionJson 为 D11 编辑态原文). */
    public record SnapshotPolicyLine(String subCode, String objCode, String ruleExpr, String eft,
                                     String conditionJson) {
        public String canonical() {
            return subCode + "|" + objCode + "|" + ruleExpr + "|" + eft
                    + "|" + (conditionJson == null ? "" : conditionJson);
        }
    }
}
