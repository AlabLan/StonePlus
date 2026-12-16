package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.catalog.PermissionPoint;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.config.EvalRuleFunction;
import io.github.alablan.stoneplus.permission.config.PermissionMatchFunction;
import io.github.alablan.stoneplus.permission.ctx.ContextAssembler;
import io.github.alablan.stoneplus.permission.ctx.CurrentHttpRequest;
import io.github.alablan.stoneplus.permission.dto.EffectiveMatchedPolicy;
import io.github.alablan.stoneplus.permission.dto.EffectivePointVO;
import io.github.alablan.stoneplus.permission.dto.EffectiveResponse;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPolicyEffectiveService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.casbin.jcasbin.main.EnforceResult;
import org.casbin.jcasbin.main.Enforcer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 权限反查实现.
 * <p>
 * 单个用户 37 点 × 候选策略小集合, 内存计算即可; g 链闭包从
 * {@code listGRolesOf(u:{id})} 起步沿子→父边 BFS.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolicyEffectiveServiceImpl implements IPolicyEffectiveService {

    private final IPolicyService policyService;
    private final CasbinEnforcerHolder enforcerHolder;
    private final UserMapper userMapper;
    private final ContextAssembler contextAssembler;

    @Override
    public EffectiveResponse effective(String userId, String scope) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.SIMULATE_TARGET_INVALID, "用户不存在: " + userId);
        }
        List<SysPolicy> rows = policyRows(scope);
        List<SysPolicy> pRows = rows.stream()
                .filter(r -> SysPolicy.TYPE_P.equals(r.getPolicyType())).toList();
        List<SysPolicy> gRows = rows.stream()
                .filter(r -> SysPolicy.TYPE_G.equals(r.getPolicyType())).toList();

        String userSubject = SysPolicy.userSubject(userId);
        // g 链闭包: 直接角色 + 继承父角色
        List<String> directRoles = policyService.listGRolesOf(userSubject);
        Map<String, List<String>> parentsByChild = new LinkedHashMap<>();
        for (SysPolicy g : gRows) {
            parentsByChild.computeIfAbsent(g.getgSubject(), k -> new ArrayList<>()).add(g.getgRole());
        }
        Set<String> closure = new LinkedHashSet<>(directRoles);
        List<String> pending = new ArrayList<>(directRoles);
        while (!pending.isEmpty()) {
            String child = pending.remove(0);
            for (String parent : parentsByChild.getOrDefault(child, List.of())) {
                if (closure.add(parent)) {
                    pending.add(parent);
                }
            }
        }
        List<String> viaChain = buildChains(userSubject, directRoles, parentsByChild);

        Enforcer enforcer = enforcerOf(scope, rows);
        Map<String, Object> ctx = contextAssembler.assemble(user, CurrentHttpRequest.get(), null);

        List<EffectivePointVO> points = new ArrayList<>(PermissionCatalog.all().size());
        for (PermissionPoint point : PermissionCatalog.all()) {
            String code = point.code();
            EnforceResult result;
            try {
                result = enforcer.enforceEx(userSubject, code, ctx);
            } catch (RuntimeException e) {
                log.warn("[permission][effective] enforceEx 异常, 按拒绝: user={} perm={} err={}",
                        userId, code, e.getMessage());
                result = new EnforceResult(false, List.of());
            }
            List<EffectiveMatchedPolicy> matched = new ArrayList<>();
            for (SysPolicy p : pRows) {
                String roleCode = SysPolicy.roleCodeOf(p.getSubCode());
                if (!closure.contains(p.getSubCode())) {
                    continue;
                }
                if (!PermissionMatchFunction.matches(code, p.getObjCode())) {
                    continue;
                }
                boolean ruleOk = SysPolicy.NO_RULE.equals(p.getRuleExpr())
                        || EvalRuleFunction.evaluate(p.getRuleExpr(), ctx);
                String verdict;
                if (!ruleOk) {
                    verdict = "RULE_REJECTED";
                } else {
                    verdict = SysPolicy.EFT_DENY.equals(p.getEft()) ? "MATCH_DENY" : "MATCH_ALLOW";
                }
                matched.add(new EffectiveMatchedPolicy(
                        roleCode, p.getObjCode(), p.getRuleExpr(), p.getEft(), ruleOk, verdict));
            }
            points.add(new EffectivePointVO(
                    code, point.name(), point.group(),
                    result.isAllow(),
                    result.getExplain() == null ? List.of() : List.copyOf(result.getExplain()),
                    List.copyOf(matched)));
        }
        return new EffectiveResponse(userId, user.getUsername(), scope, viaChain, List.copyOf(points));
    }

    /** 取 scope 对应的 p 行全集 + 恒 PUBLISHED 的 g 行 (DRAFT 空时拒). */
    private List<SysPolicy> policyRows(String scope) {
        List<SysPolicy> rows = new ArrayList<>();
        if ("PUBLISHED".equals(scope)) {
            rows.addAll(policyService.listPublishedP());
        } else if ("DRAFT".equals(scope)) {
            List<SysPolicy> drafts = policyService.listDraftP();
            if (drafts.isEmpty()) {
                throw new BusinessException(ResultCode.POLICY_NO_DRAFT);
            }
            rows.addAll(drafts);
        } else {
            throw new BusinessException(ResultCode.SIMULATE_SCOPE_INVALID);
        }
        rows.addAll(policyService.listPublishedG());
        return rows;
    }

    private Enforcer enforcerOf(String scope, List<SysPolicy> rows) {
        if ("PUBLISHED".equals(scope)) {
            return enforcerHolder.enforcer();
        }
        return enforcerHolder.buildEnforcer(rows);
    }

    /** u:{id} → 每个直接角色 → 沿继承链到根的路径串. */
    private List<String> buildChains(String userSubject, List<String> directRoles,
                                     Map<String, List<String>> parentsByChild) {
        List<String> chains = new ArrayList<>();
        for (String direct : directRoles) {
            List<String> path = new ArrayList<>();
            path.add(userSubject);
            String cursor = direct;
            Set<String> seen = new LinkedHashSet<>();
            while (cursor != null && seen.add(cursor)) {
                path.add(cursor);
                cursor = parentsByChild.getOrDefault(cursor, List.of()).stream().findFirst().orElse(null);
            }
            chains.add(String.join(" → ", path));
        }
        return List.copyOf(chains);
    }
}
