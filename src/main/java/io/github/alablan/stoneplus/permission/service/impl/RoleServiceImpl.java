package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.dto.RoleCreateRequest;
import io.github.alablan.stoneplus.permission.dto.RoleParentsVO;
import io.github.alablan.stoneplus.permission.dto.RoleUpdateRequest;
import io.github.alablan.stoneplus.permission.dto.RoleVO;
import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.entity.SysRole;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import io.github.alablan.stoneplus.permission.mapper.SysRoleMapper;
import io.github.alablan.stoneplus.permission.service.IPolicyChangeLogService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 角色 CRUD 实现 (builtin 保护 + 乐观锁 + 审计).
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class RoleServiceImpl implements IRoleService {

    private final SysRoleMapper roleMapper;
    private final SysPolicyMapper policyMapper;
    private final IPolicyChangeLogService changeLogService;
    private final CasbinEnforcerHolder enforcerHolder;

    @Override
    public List<RoleVO> listAll() {
        return roleMapper.selectList(new LambdaQueryWrapper<SysRole>().orderByAsc(SysRole::getCode))
                .stream().map(this::toVO).toList();
    }

    @Override
    public RoleVO getByCode(String code) {
        return toVO(getEntityByCode(code));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleVO create(RoleCreateRequest req) {
        if (exists(req.code())) {
            throw new BusinessException(ResultCode.ROLE_CODE_DUPLICATE);
        }
        SysRole role = new SysRole();
        role.setCode(req.code());
        role.setName(req.name());
        role.setDescription(req.description());
        role.setBuiltin(0);
        role.setStatus(1);
        roleMapper.insert(role);
        changeLogService.log(PolicyChangeType.ROLE_CREATE,
                Map.of("code", role.getCode(), "name", role.getName()));
        return toVO(role);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleVO update(String code, RoleUpdateRequest req) {
        SysRole existing = getEntityByCode(code);
        // v3: ADMIN 角色不可删不可改 (预设其余角色仅防删, 元数据与授权均可编辑)
        if (BuiltinRoles.ADMIN.equals(code)) {
            throw new BusinessException(ResultCode.ROLE_ADMIN_IMMUTABLE);
        }
        SysRole update = new SysRole();
        update.setId(existing.getId());
        update.setVersion(existing.getVersion()); // 乐观锁: updateById 前同步旧版本号
        update.setName(req.name());
        update.setDescription(req.description());
        boolean disabling = req.status() != null && req.status() == 0 && existing.getStatus() == 1;
        if (req.status() != null) {
            update.setStatus(req.status());
        }
        roleMapper.updateById(update);
        if (disabling) {
            changeLogService.log(PolicyChangeType.ROLE_DISABLE, Map.of("code", code));
        }
        return getByCode(code);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String code) {
        SysRole existing = getEntityByCode(code);
        if (existing.getBuiltin() == 1) {
            throw new BusinessException(ResultCode.ROLE_BUILTIN_IMMUTABLE);
        }
        String roleSubject = SysPolicy.roleSubject(code);
        // 级联清理: 该角色的 p 行 + 双向 g 行 (作为子主体的绑定 / 作为父角色的继承)
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                .eq(SysPolicy::getSubCode, roleSubject));
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                .and(w -> w.eq(SysPolicy::getgSubject, roleSubject)
                        .or().eq(SysPolicy::getgRole, roleSubject)));
        roleMapper.deleteById(existing.getId());
        changeLogService.log(PolicyChangeType.ROLE_DELETE,
                Map.of("code", code, "cascade", "p+g rows removed"));
        enforcerHolder.reload();
    }

    @Override
    public boolean exists(String code) {
        return roleMapper.selectCount(new LambdaQueryWrapper<SysRole>().eq(SysRole::getCode, code)) > 0;
    }

    // ============ v3 块4: 角色父继承 (g r:子→r:父) ============

    @Override
    public RoleParentsVO getParents(String code) {
        getEntityByCode(code);
        // v3: ADMIN 不参与继承体系, 父子两侧一并锁定 (与 setParents 对称)
        if (BuiltinRoles.ADMIN.equals(code)) {
            throw new BusinessException(ResultCode.ROLE_ADMIN_IMMUTABLE);
        }
        String child = SysPolicy.roleSubject(code);
        List<String> parentCodes = policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                        .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                        .eq(SysPolicy::getgSubject, child)
                        .orderByAsc(SysPolicy::getgRole))
                .stream().map(SysPolicy::getgRole).map(SysPolicy::roleCodeOf)
                .filter(java.util.Objects::nonNull).toList();
        return new RoleParentsVO(code, toParentRoles(parentCodes));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleParentsVO setParents(String code, List<String> parentCodes) {
        getEntityByCode(code);
        // v3: ADMIN 不可作为子被编辑 (通配角色无继承语义)
        if (BuiltinRoles.ADMIN.equals(code)) {
            throw new BusinessException(ResultCode.ROLE_ADMIN_IMMUTABLE);
        }
        Set<String> target = new LinkedHashSet<>(parentCodes);
        for (String parent : target) {
            // v3: ADMIN 不可作为父被继承 (他人继承超管 = 变相全员超管)
            if (BuiltinRoles.ADMIN.equals(parent)) {
                throw new BusinessException(ResultCode.ROLE_ADMIN_INHERIT_FORBIDDEN);
            }
            if (!exists(parent)) {
                throw new BusinessException(ResultCode.ROLE_NOT_FOUND,
                        ResultCode.ROLE_NOT_FOUND.getMessage() + ": " + parent);
            }
        }
        if (target.contains(code)) {
            throw new BusinessException(ResultCode.ROLE_INHERIT_CYCLE);
        }
        // 环检测 (DFS): 加入 code→parent 边后, 若任一 parent 可达 code 即成环
        Map<String, List<String>> parentsOf = buildParentAdjacency();
        for (String parent : target) {
            if (reaches(parentsOf, parent, code)) {
                throw new BusinessException(ResultCode.ROLE_INHERIT_CYCLE);
            }
        }
        String child = SysPolicy.roleSubject(code);
        List<String> before = getParents(code).parents().stream()
                .map(RoleParentsVO.ParentRole::code).toList();
        // 全量替换: 删旧插新
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                .eq(SysPolicy::getgSubject, child));
        for (String parent : target) {
            SysPolicy row = new SysPolicy();
            row.setPolicyType(SysPolicy.TYPE_G);
            row.setRuleExpr(SysPolicy.NO_RULE);
            row.setEft(SysPolicy.EFT_ALLOW);
            row.setgSubject(child);
            row.setgRole(SysPolicy.roleSubject(parent));
            row.setPublishStatus(SysPolicy.STATUS_PUBLISHED); // g 行恒 PUBLISHED (D10)
            policyMapper.insert(row);
        }
        changeLogService.log(PolicyChangeType.ROLE_PARENT_UPDATE,
                Map.of("roleCode", code, "before", before, "after", List.copyOf(target)));
        enforcerHolder.reload();
        return getParents(code);
    }

    /** 角色间继承邻接表: child → parents (仅 r:→r: 边, 排除用户绑定). */
    private Map<String, List<String>> buildParentAdjacency() {
        Map<String, List<String>> parentsOf = new LinkedHashMap<>();
        for (SysPolicy g : policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G))) {
            String child = SysPolicy.roleCodeOf(g.getgSubject());
            String parent = SysPolicy.roleCodeOf(g.getgRole());
            if (child != null && parent != null) {
                parentsOf.computeIfAbsent(child, k -> new ArrayList<>()).add(parent);
            }
        }
        return parentsOf;
    }

    /** DFS: source 沿父链是否可达 needle (visited 去重防环数据下死循环). */
    private boolean reaches(Map<String, List<String>> parentsOf, String source, String needle) {
        Set<String> visited = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>();
        stack.add(source);
        while (!stack.isEmpty()) {
            String current = stack.remove(stack.size() - 1);
            if (needle.equals(current)) {
                return true;
            }
            if (!visited.add(current)) {
                continue;
            }
            stack.addAll(parentsOf.getOrDefault(current, List.of()));
        }
        return false;
    }

    private List<RoleParentsVO.ParentRole> toParentRoles(List<String> parentCodes) {
        if (parentCodes.isEmpty()) {
            return List.of();
        }
        Map<String, String> nameByCode = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                        .in(SysRole::getCode, parentCodes))
                .stream().collect(java.util.stream.Collectors.toMap(
                        SysRole::getCode, SysRole::getName, (a, b) -> a));
        return parentCodes.stream()
                .map(c -> new RoleParentsVO.ParentRole(c, nameByCode.getOrDefault(c, c)))
                .toList();
    }

    SysRole getEntityByCode(String code) {
        SysRole role = roleMapper.selectOne(new LambdaQueryWrapper<SysRole>().eq(SysRole::getCode, code));
        if (role == null) {
            throw new BusinessException(ResultCode.ROLE_NOT_FOUND);
        }
        return role;
    }

    private RoleVO toVO(SysRole role) {
        return new RoleVO(role.getId(), role.getCode(), role.getName(), role.getDescription(),
                role.getBuiltin() != null && role.getBuiltin() == 1,
                role.getStatus(), role.getCreateTime());
    }
}
