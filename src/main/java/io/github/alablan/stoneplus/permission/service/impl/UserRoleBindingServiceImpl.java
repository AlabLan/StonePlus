package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import io.github.alablan.stoneplus.permission.service.IPolicyChangeLogService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import io.github.alablan.stoneplus.permission.service.IUserRoleBindingService;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用户-角色绑定实现 (D10 直改直生效 + 审计 + 自杀保护).
 * <p>
 * v3: g 行为唯一真相源; 自杀保护的 ADMIN 判定只认 g 绑定
 * (CurrentUser 不再携带主角色).
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class UserRoleBindingServiceImpl implements IUserRoleBindingService {

    private final IPolicyService policyService;
    private final IRoleService roleService;
    private final IPolicyChangeLogService changeLogService;
    private final CasbinEnforcerHolder enforcerHolder;
    private final UserMapper userMapper;
    private final SysPolicyMapper policyMapper;

    @Override
    public List<String> getUserRoleCodes(String userId) {
        String sub = SysPolicy.userSubject(userId);
        return policyService.listGRolesOf(sub).stream()
                .map(SysPolicy::roleCodeOf)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    @Override
    public Map<String, List<String>> rolesOfUsers(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<String> subjects = userIds.stream().distinct().map(SysPolicy::userSubject).toList();
        Map<String, List<String>> out = new LinkedHashMap<>();
        policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                        .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                        .in(SysPolicy::getgSubject, subjects)
                        .orderByAsc(SysPolicy::getgRole))
                .forEach(g -> {
                    String userId = SysPolicy.userIdOf(g.getgSubject());
                    String role = SysPolicy.roleCodeOf(g.getgRole());
                    if (userId != null && role != null) {
                        out.computeIfAbsent(userId, k -> new java.util.ArrayList<>()).add(role);
                    }
                });
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<String> assignRoles(String userId, List<String> roleCodes) {
        if (userMapper.selectById(userId) == null) {
            throw new BusinessException(ResultCode.ROLE_ASSIGN_USER_NOT_FOUND);
        }
        Set<String> target = new LinkedHashSet<>(roleCodes);
        for (String code : target) {
            if (!roleService.exists(code)) {
                throw new BusinessException(ResultCode.ROLE_NOT_FOUND,
                        ResultCode.ROLE_NOT_FOUND.getMessage() + ": " + code);
            }
        }
        // 自杀保护: 不得移除自己全部 ADMIN 绑定 (D10; v3 判定只认 g 行)
        var operator = SecurityContext.get();
        if (operator != null && operator.userId().equals(userId)) {
            boolean hadAdmin = getUserRoleCodes(userId).contains(BuiltinRoles.ADMIN);
            if (hadAdmin && !target.contains(BuiltinRoles.ADMIN)) {
                throw new BusinessException(ResultCode.ROLE_CANNOT_REMOVE_OWN_ADMIN);
            }
        }

        String sub = SysPolicy.userSubject(userId);
        List<String> before = getUserRoleCodes(userId);
        Set<String> beforeSet = new LinkedHashSet<>(before);
        for (String code : target) {
            if (!beforeSet.contains(code)) {
                policyService.insertGIfAbsent(sub, SysPolicy.roleSubject(code));
            }
        }
        for (String code : beforeSet) {
            if (!target.contains(code)) {
                policyService.deleteG(sub, SysPolicy.roleSubject(code));
            }
        }
        List<String> after = getUserRoleCodes(userId);
        changeLogService.log(PolicyChangeType.ROLE_ASSIGN,
                Map.of("userId", userId, "before", before, "after", after));
        enforcerHolder.reload();
        return after;
    }
}
