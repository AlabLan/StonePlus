package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.entity.SysRole;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyMapper;
import io.github.alablan.stoneplus.permission.mapper.SysRoleMapper;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 幂等播种实现 (角色体系 v3, SPEC_PERMISSION_SYSTEM §0.2 v3 决策).
 * <p>
 * 两层模型播种: {@code r:ADMIN} 单行通配 p ('*') + 预设 11 角色
 * (builtin=1 防删, 授权可编辑) + 岗位角色 g→BASE 继承链 7 行.
 * <p>
 * 含 v3 一次性迁移段 (幂等): 老角色 GUEST/USER/POWER_USER 的定义、p 行、
 * 旧继承链与用户 g 绑定按映射表换绑/清理 (r:USER→r:FULL_OPERATOR;
 * r:POWER_USER→r:FULL_OPERATOR + r:SENSITIVE_DATA; r:GUEST 绑定直接删除).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionSeedServiceImpl implements IPermissionSeedService {

    /** ADMIN 通配授权 obj (SPEC §2 permMatch: "*" 匹配一切). */
    private static final String WILDCARD = "*";

    private final SysRoleMapper roleMapper;
    private final SysPolicyMapper policyMapper;
    private final IPolicyService policyService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void seedAll() {
        migrateLegacyRoles();
        seedBuiltinRoles();
        seedInheritanceG();
        seedAdminWildcard();
        seedPresetPolicies();
    }

    /** 预设 12 角色 (ADMIN + 11 预设), builtin=1 防删; 授权可编辑 (预设与自定义同层). */
    private void seedBuiltinRoles() {
        insertRoleIfAbsent(BuiltinRoles.ADMIN, "管理员", "唯一特殊角色: 通配授权, 不可删/不可改/授权不可编辑");
        for (Map.Entry<String, String[]> entry : BuiltinRoles.PRESET.entrySet()) {
            insertRoleIfAbsent(entry.getKey(), entry.getValue()[0], entry.getValue()[1]);
        }
    }

    private void insertRoleIfAbsent(String code, String name, String description) {
        Long count = roleMapper.selectCount(new LambdaQueryWrapper<SysRole>().eq(SysRole::getCode, code));
        if (count > 0) {
            return;
        }
        SysRole role = new SysRole();
        role.setCode(code);
        role.setName(name);
        role.setDescription(description);
        role.setBuiltin(1);
        role.setStatus(1);
        roleMapper.insert(role);
    }

    /** g 继承链 (子→父): 7 个岗位角色 → r:BASE. */
    private void seedInheritanceG() {
        for (String[] edge : BuiltinRoles.INHERITANCE) {
            policyService.insertGIfAbsent(SysPolicy.roleSubject(edge[0]), SysPolicy.roleSubject(edge[1]));
        }
    }

    /**
     * ADMIN 单行通配: 收敛 {@code r:ADMIN} 的 PUBLISHED p 行为唯一一行 ('*', allow).
     * 幂等: 先全删再幂等插入 — 老种子的 4 行 admin:* 由此收敛; 收敛后重跑 (
     * 删一行插一行) 行数不变.
     */
    private void seedAdminWildcard() {
        String adminSub = SysPolicy.roleSubject(BuiltinRoles.ADMIN);
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_PUBLISHED)
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                .eq(SysPolicy::getSubCode, adminSub));
        policyService.insertPIfAbsent(adminSub, WILDCARD);
    }

    /** 预设 11 角色种子授权: BuiltinRoles.PRESET_GRANTS 逐点插 p 行 (已存在跳过). */
    private void seedPresetPolicies() {
        for (Map.Entry<String, java.util.Set<String>> entry : BuiltinRoles.PRESET_GRANTS.entrySet()) {
            String sub = SysPolicy.roleSubject(entry.getKey());
            for (String permCode : entry.getValue()) {
                policyService.insertPIfAbsent(sub, permCode);
            }
        }
    }

    // ============ v3 一次性迁移段 (幂等) ============

    /**
     * 老角色退役迁移 — 每个步骤都是"删 (幂等) + insertGIfAbsent (幂等)",
     * 重跑/中断续跑均安全:
     * <ol>
     *     <li>用户 g 换绑: r:USER→r:FULL_OPERATOR; r:POWER_USER→r:FULL_OPERATOR + r:SENSITIVE_DATA;
     *         r:GUEST 绑定直接删除 (PENDING_APPROVAL 用户天然零权限)</li>
     *     <li>旧继承链与悬挂绑定: 三个老角色码作为子/父的全部 g 行删除</li>
     *     <li>老角色 p 行 (PUBLISHED + DRAFT) 全删</li>
     *     <li>老角色 sys_role 定义删除</li>
     * </ol>
     */
    private void migrateLegacyRoles() {
        for (String legacy : BuiltinRoles.RETIRED) {
            String oldRole = SysPolicy.roleSubject(legacy);
            List<SysPolicy> bindings = policyMapper.selectList(new LambdaQueryWrapper<SysPolicy>()
                    .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                    .eq(SysPolicy::getgRole, oldRole));
            for (SysPolicy binding : bindings) {
                String subject = binding.getgSubject();
                if (SysPolicy.userIdOf(subject) == null) {
                    // 角色作为子角色的悬挂绑定 (如旧继承链 r:USER→r:GUEST) — 只删不换
                    continue;
                }
                if ("USER".equals(legacy)) {
                    policyService.insertGIfAbsent(subject, SysPolicy.roleSubject(BuiltinRoles.FULL_OPERATOR));
                } else if ("POWER_USER".equals(legacy)) {
                    policyService.insertGIfAbsent(subject, SysPolicy.roleSubject(BuiltinRoles.FULL_OPERATOR));
                    policyService.insertGIfAbsent(subject, SysPolicy.roleSubject(BuiltinRoles.SENSITIVE_DATA));
                }
                // GUEST: 无映射, 绑定直接删除
            }
        }
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_G)
                .and(w -> {
                    for (String legacy : BuiltinRoles.RETIRED) {
                        String oldRole = SysPolicy.roleSubject(legacy);
                        w.or(q -> q.eq(SysPolicy::getgSubject, oldRole))
                                .or(q -> q.eq(SysPolicy::getgRole, oldRole));
                    }
                }));
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                .in(SysPolicy::getSubCode,
                        BuiltinRoles.RETIRED.stream().map(SysPolicy::roleSubject).toList()));
        policyMapper.delete(new LambdaQueryWrapper<SysPolicy>()
                .eq(SysPolicy::getPolicyType, SysPolicy.TYPE_P)
                .eq(SysPolicy::getPublishStatus, SysPolicy.STATUS_DRAFT)
                .eq(SysPolicy::getSubCode, SysPolicy.roleSubject(BuiltinRoles.ADMIN)));
        roleMapper.delete(new LambdaQueryWrapper<SysRole>().in(SysRole::getCode, BuiltinRoles.RETIRED));
        log.info("[permission] v3 迁移段完成: GUEST/USER/POWER_USER 定义与 p/g 行已清理/换绑");
    }
}
