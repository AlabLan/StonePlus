package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.dto.SimulateRequest;
import io.github.alablan.stoneplus.permission.dto.SimulateResponse;
import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.ctx.ContextAssembler;
import io.github.alablan.stoneplus.permission.ctx.CurrentHttpRequest;
import io.github.alablan.stoneplus.permission.service.IPolicyChangeLogService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicySimulationService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.casbin.jcasbin.main.EnforceResult;
import org.casbin.jcasbin.main.Enforcer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 正向仿真实现.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class PolicySimulationServiceImpl implements IPolicySimulationService {

    private final IPolicyService policyService;
    private final IRoleService roleService;
    private final IPolicyChangeLogService changeLogService;
    private final CasbinEnforcerHolder enforcerHolder;
    private final UserMapper userMapper;
    private final ContextAssembler contextAssembler;

    @Override
    public SimulateResponse simulate(SimulateRequest request) {
        if (!PermissionCatalog.contains(request.permCode())) {
            throw new BusinessException(ResultCode.POLICY_PERM_CODE_INVALID,
                    ResultCode.POLICY_PERM_CODE_INVALID.getMessage() + ": " + request.permCode());
        }
        String subject = resolveSubject(request);
        Enforcer enforcer = switch (request.scope()) {
            case "PUBLISHED" -> enforcerHolder.enforcer();
            case "DRAFT" -> buildDraftEnforcer();
            default -> throw new BusinessException(ResultCode.SIMULATE_SCOPE_INVALID);
        };
        // Phase 3: 装配三维上下文 (USER 目标带 user.* 维度) + ctxOverride 覆盖, 真实参与 evalRule
        User targetUser = "USER".equals(request.targetType())
                ? userMapper.selectById(request.targetId()) : null;
        Map<String, Object> ctx = contextAssembler.assemble(
                targetUser, CurrentHttpRequest.get(), request.ctxOverride());
        EnforceResult result;
        try {
            result = enforcer.enforceEx(subject, request.permCode(), ctx);
        } catch (RuntimeException e) {
            // fail-closed: 仿真异常视为拒绝
            result = new EnforceResult(false, List.of("enforceEx error: " + e.getMessage()));
        }
        List<String> explains = result.getExplain() == null ? List.of() : List.copyOf(result.getExplain());
        SimulateResponse response = new SimulateResponse(
                "USER".equals(request.targetType()) ? "USER" : "ROLE",
                request.targetId(), subject, request.permCode(), request.scope(),
                result.isAllow(), explains, ctx);
        changeLogService.log(PolicyChangeType.SIMULATE, Map.of(
                "targetType", request.targetType(),
                "targetId", request.targetId(),
                "permCode", request.permCode(),
                "scope", request.scope(),
                "allowed", result.isAllow(),
                "explains", explains));
        return response;
    }

    /** DRAFT scope: 草稿 p 行 + PUBLISHED g 行 (g 不进草稿, D10) 现造一次性 Enforcer. */
    private Enforcer buildDraftEnforcer() {
        List<SysPolicy> drafts = policyService.listDraftP();
        if (drafts.isEmpty()) {
            throw new BusinessException(ResultCode.POLICY_NO_DRAFT);
        }
        List<SysPolicy> rows = new ArrayList<>(drafts);
        rows.addAll(policyService.listPublishedG());
        return enforcerHolder.buildEnforcer(rows);
    }

    private String resolveSubject(SimulateRequest request) {
        if ("USER".equals(request.targetType())) {
            if (userMapper.selectById(request.targetId()) == null) {
                throw new BusinessException(ResultCode.SIMULATE_TARGET_INVALID,
                        "用户不存在: " + request.targetId());
            }
            return SysPolicy.userSubject(request.targetId());
        }
        if ("ROLE".equals(request.targetType())) {
            if (!roleService.exists(request.targetId())) {
                throw new BusinessException(ResultCode.SIMULATE_TARGET_INVALID,
                        "角色不存在: " + request.targetId());
            }
            return SysPolicy.roleSubject(request.targetId());
        }
        throw new BusinessException(ResultCode.SIMULATE_TARGET_INVALID,
                "targetType 非法: " + request.targetType());
    }
}
