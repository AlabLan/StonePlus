package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.condition.ConditionNode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.dto.GLineView;
import io.github.alablan.stoneplus.permission.dto.ModelInfoVO;
import io.github.alablan.stoneplus.permission.dto.PolicyLineView;
import io.github.alablan.stoneplus.permission.dto.PolicySetDiff;
import io.github.alablan.stoneplus.permission.dto.PolicyViewVO;
import io.github.alablan.stoneplus.permission.dto.RoleVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotDetailVO;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.entity.SysPolicySnapshot;
import io.github.alablan.stoneplus.permission.mapper.SysPolicySnapshotMapper;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicyViewService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import io.github.alablan.stoneplus.permission.service.ModelInfoParser;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 策略检视服务实现 (Policy Inspector §3).
 * <p>
 * 富化口径: 角色名 = roleService.listAll() 一次取全; username = u:{id} 二次 in 查询
 * user 表批量回填 (同 UserSessionServiceImpl 模式); objName = PermissionCatalog 反查.
 * 全部只读直读, 无锁 (SPEC §3 并发段).
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class PolicyViewServiceImpl implements IPolicyViewService {

    private final IPolicyService policyService;
    private final CasbinEnforcerHolder enforcerHolder;
    private final IRoleService roleService;
    private final UserMapper userMapper;
    private final SysPolicySnapshotMapper snapshotMapper;

    @Override
    public PolicyViewVO policyView() {
        ModelInfoVO model = ModelInfoParser.parse(enforcerHolder.modelText());
        List<SysPolicy> published = policyService.listPublishedP();
        List<SysPolicy> drafts = policyService.listDraftP();
        List<SysPolicy> gRows = policyService.listPublishedG();

        Names names = resolveNames(List.of(published, drafts), gRows);
        List<PolicyLineView> publishedP = enrichP(rawLines(published), names);
        boolean hasDraft = !drafts.isEmpty();
        List<PolicyLineView> draftP = hasDraft ? enrichP(rawLines(drafts), names) : null;
        // PV6: diff 与 PolicyServiceImpl keyOf/sameContent 同口径 (sub|obj 键, canonical 内容)
        PolicySetDiff diff = hasDraft
                ? PolicySetDiff.of(published, drafts, PolicyViewServiceImpl::keyOf,
                PolicyViewServiceImpl::canonicalOf)
                : null;
        return new PolicyViewVO(
                model,
                new PolicyViewVO.PublishedPSection(publishedP),
                new PolicyViewVO.DraftPSection(hasDraft, policyService.currentDraftToken(), draftP),
                enrichG(gRows, names),
                diff);
    }

    @Override
    public SnapshotDetailVO snapshotDetail(String snapshotId) {
        SysPolicySnapshot snapshot = snapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new BusinessException(ResultCode.SNAPSHOT_NOT_FOUND);
        }
        List<PolicyServiceImpl.SnapshotPolicyLine> lines = JsonUtils.fromJson(
                snapshot.getSnapshotData(),
                new TypeReference<>() {
                });
        if (lines == null) {
            throw new BusinessException(ResultCode.SNAPSHOT_DATA_INVALID);
        }
        // 富化与 policyView 同一组装 (PV2); diff 前把双方统一成 SnapshotPolicyLine 形状 —
        // canonical 含 conditionJson (D11), 老快照无 conditionJson 行的天然对 null 兼容
        Names names = resolveNamesOfSubjectLines(lines);
        List<PolicyLineView> p = enrichP(toRawLines(lines), names);
        List<PolicyServiceImpl.SnapshotPolicyLine> publishedAsLines = policyService.listPublishedP()
                .stream()
                .map(row -> new PolicyServiceImpl.SnapshotPolicyLine(row.getSubCode(), row.getObjCode(),
                        row.getRuleExpr(), row.getEft(), row.getConditionJson()))
                .toList();
        PolicySetDiff diff = PolicySetDiff.of(publishedAsLines, lines,
                PolicyViewServiceImpl::keyOf, PolicyViewServiceImpl::canonicalOf);
        return new SnapshotDetailVO(
                snapshot.getId(),
                snapshot.getName(),
                snapshot.getDescription(),
                snapshot.getKind(),
                snapshot.getOperator(),
                snapshot.getPolicyCount() == null ? 0 : snapshot.getPolicyCount(),
                snapshot.getChecksum(),
                snapshot.getIsHead() != null && snapshot.getIsHead() == 1,
                snapshot.getCreateTime(),
                p,
                null, // g 恒 null (PV5 语义占位)
                diff);
    }

    private List<RawPLine> toRawLines(List<PolicyServiceImpl.SnapshotPolicyLine> lines) {
        return lines.stream()
                .map(l -> new RawPLine(l.subCode(), l.objCode(), l.ruleExpr(), l.eft(), l.conditionJson()))
                .toList();
    }

    // ============ 富化 (快照详情共用同一组装) ============

    /** 统一原始行表示 (SysPolicy 行 与 快照 SnapshotPolicyLine 两方输入). */
    record RawPLine(String sub, String obj, String rule, String eft, String conditionJson) {
    }

    /** p 行富化 (升序 sub, obj 输出确定性). */
    List<PolicyLineView> enrichP(List<RawPLine> rows, Names names) {
        return rows.stream()
                .sorted(Comparator.comparing(RawPLine::sub).thenComparing(RawPLine::obj))
                .map(r -> toLineView(r, names))
                .toList();
    }

    /** g 行富化 + kind 判定 (u: 前缀 = 用户绑定; 升序 subject, role). */
    List<GLineView> enrichG(List<SysPolicy> gRows, Names names) {
        return gRows.stream()
                .sorted(Comparator.comparing(SysPolicy::getgSubject).thenComparing(SysPolicy::getgRole))
                .map(g -> {
                    String subject = g.getgSubject();
                    String role = g.getgRole();
                    boolean userBinding = subject != null && subject.startsWith("u:");
                    String username = userBinding ? names.usernames().get(SysPolicy.userIdOf(subject)) : null;
                    String subjectName = userBinding ? username
                            : names.roleNames().get(SysPolicy.roleCodeOf(subject));
                    return new GLineView(
                            subject,
                            role,
                            userBinding ? GLineView.Kind.USER_BINDING : GLineView.Kind.ROLE_INHERIT,
                            new GLineView.GDisplay(username, subjectName,
                                    names.roleNames().get(SysPolicy.roleCodeOf(role))));
                })
                .toList();
    }

    private PolicyLineView toLineView(RawPLine r, Names names) {
        boolean userSub = r.sub() != null && r.sub().startsWith("u:");
        PolicyLineView.Wildcard wildcard = wildcardOf(r.obj());
        String subName = userSub
                ? names.usernames().get(SysPolicy.userIdOf(r.sub()))
                : names.roleNames().get(SysPolicy.roleCodeOf(r.sub()));
        String objName = wildcard == PolicyLineView.Wildcard.NONE
                ? PermissionCatalog.find(r.obj()).map(p -> p.name()).orElse(null)
                : null;
        return new PolicyLineView(
                r.sub(),
                r.obj(),
                r.rule(),
                r.eft(),
                new PolicyLineView.PolicyDisplay(
                        userSub ? PolicyLineView.SubKind.USER : PolicyLineView.SubKind.ROLE,
                        subName,
                        objName,
                        wildcard,
                        conditionOf(r.conditionJson())));
    }

    private PolicyLineView.Wildcard wildcardOf(String obj) {
        if ("*".equals(obj)) {
            return PolicyLineView.Wildcard.GLOBAL;
        }
        if (obj != null && obj.endsWith(":*")) {
            return PolicyLineView.Wildcard.TAIL;
        }
        return PolicyLineView.Wildcard.NONE;
    }

    /** condition_json 原文 → 语法树 (无条件/损坏数据 → null, 不阻断读取, 同 listDraftLines 口径). */
    private ConditionNode conditionOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return JsonUtils.fromJson(raw, ConditionNode.class);
    }

    // ============ 名字批量回填 ============

    /** 一次组装的全部名字 (角色名 + username), 单次角色查询 + 单次用户 in 查询. */
    record Names(Map<String, String> roleNames, Map<String, String> usernames) {
    }

    private Names resolveNames(Collection<List<SysPolicy>> pRowSets, Collection<SysPolicy> gRows) {
        Set<String> userIds = new LinkedHashSet<>();
        for (List<SysPolicy> rows : pRowSets) {
            for (SysPolicy p : rows) {
                addUserId(userIds, p.getSubCode());
            }
        }
        for (SysPolicy g : gRows) {
            addUserId(userIds, g.getgSubject());
        }
        return new Names(loadRoleNames(), loadUsernames(userIds));
    }

    /** 快照行 sub 收集 u:{id} + 名字加载. */
    private Names resolveNamesOfSubjectLines(List<PolicyServiceImpl.SnapshotPolicyLine> lines) {
        Set<String> userIds = new LinkedHashSet<>();
        for (PolicyServiceImpl.SnapshotPolicyLine line : lines) {
            addUserId(userIds, line.subCode());
        }
        return new Names(loadRoleNames(), loadUsernames(userIds));
    }

    private Map<String, String> loadRoleNames() {
        return roleService.listAll().stream()
                .collect(Collectors.toMap(RoleVO::code, RoleVO::name, (a, b) -> a));
    }

    private Map<String, String> loadUsernames(Set<String> userIds) {
        return userIds.isEmpty()
                ? Map.of()
                : userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));
    }

    private void addUserId(Set<String> userIds, String subject) {
        String userId = SysPolicy.userIdOf(subject);
        if (userId != null) {
            userIds.add(userId);
        }
    }

    // ============ row 适配 ============

    private List<RawPLine> rawLines(List<SysPolicy> rows) {
        List<RawPLine> list = new ArrayList<>(rows.size());
        for (SysPolicy p : rows) {
            list.add(new RawPLine(p.getSubCode(), p.getObjCode(), p.getRuleExpr(), p.getEft(),
                    p.getConditionJson()));
        }
        return list;
    }

    /** sub|obj 分组键 (与 PolicyServiceImpl.keyOf 同口径). */
    static String keyOf(SysPolicy p) {
        return p.getSubCode() + "|" + p.getObjCode();
    }

    /** 内容规整串 (与 PolicyServiceImpl.canonical 同口径). */
    static String canonicalOf(SysPolicy p) {
        return p.getSubCode() + "|" + p.getObjCode() + "|" + p.getRuleExpr() + "|" + p.getEft();
    }

    static String keyOf(PolicyServiceImpl.SnapshotPolicyLine line) {
        return line.subCode() + "|" + line.objCode();
    }

    /** 快照行内容规整串 (含 conditionJson, D11 双字段制全程流转). */
    static String canonicalOf(PolicyServiceImpl.SnapshotPolicyLine line) {
        return line.canonical();
    }
}
