package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.catalog.PermissionPoint;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 种子矩阵 IT (SPEC_PERMISSION_SYSTEM §8 + SPEC_OPTION_CHANNEL §2) — 本项目的 "p.o 事故" 防线:
 * <b>新角色集 (12 角色) × 43 权限点逐点 enforce, 与 v3 显式期望矩阵全等</b>.
 * <p>
 * v3 两层模型期望口径 (SPEC §0.2 v3 决策 + SPEC_OPTION_CHANNEL §2 引用数据通道
 * + SPEC_RELEASE_ROLLBACK §9.1 发版两点 + SPEC_RESTART 重启两点):
 * <ul>
 *     <li>ADMIN: 单行通配 p(r:ADMIN,'*') → 43/43 全绿</li>
 *     <li>预设 11 角色 = BuiltinRoles.PRESET_GRANTS 直接授权并集;
 *         7 个岗位角色额外经 g→BASE 继承 4 点 (workbench:view/option:read/auth:profile:edit/auth:password:edit)</li>
 *     <li>FULL_OPERATOR = 8 岗位并集 36 点; SENSITIVE_DATA = 涉敏 3 点, 不预挂任何岗位</li>
 *     <li>OPS_READONLY = 全 :view 12 点 + 引用数据 1 点 + 自助 2 点, 自含不继承 BASE</li>
 * </ul>
 * 断言打到 casbin (种子策略 + g 继承), 注册/播种错误都会让本矩阵红.
 *
 * @author Yanglf
 */
class PermissionSeedMatrixIT extends IntegrationTestBase {

    /** BASE 的 4 点 (岗位角色经继承获得). */
    private static final Set<String> BASE_GRANTS = BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.BASE);
    /** 涉敏卡 3 点 (不在任何岗位的并集里). */
    private static final Set<String> SENSITIVE_GRANTS = BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.SENSITIVE_DATA);

    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private CasbinEnforcerHolder enforcerHolder;

    /** 每个被测角色一个用户 (g 直绑该角色). */
    private final Map<String, User> userByRole = new LinkedHashMap<>();

    @BeforeEach
    void seedAndUsers() {
        List<String> roles = new ArrayList<>();
        roles.add(BuiltinRoles.ADMIN);
        roles.addAll(BuiltinRoles.PRESET.keySet());
        for (String role : roles) {
            userByRole.put(role, createUser("mx-" + role.toLowerCase().replace('_', '-'),
                    "Pass1234", List.of(role), UserStatus.ACTIVE));
        }
        seedService.seedAll();
        enforcerHolder.reload();
    }

    /** 测试自身正确性: 43 点 = 预设授权并集 39 (含涉敏 3 点) + ADMIN 独占 4 个 admin:* 管理点. */
    @Test
    void preset_grants_partition_the_catalog() {
        Set<String> catalog = PermissionCatalog.all().stream().map(PermissionPoint::code)
                .collect(Collectors.toSet());
        assertThat(catalog).hasSize(43);
        Set<String> presetUnion = BuiltinRoles.PRESET_GRANTS.values().stream()
                .flatMap(Set::stream).collect(Collectors.toSet());
        // 预设并集 39 点 = 43 - 4 个 admin:* 管理点; FULL_OPERATOR 自含 36 点并集
        assertThat(presetUnion).hasSize(39)
                .doesNotContain("admin:user:manage", "admin:session:manage",
                        "admin:log:view", "admin:role:manage");
        assertThat(BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.FULL_OPERATOR)).hasSize(36);
        assertThat(SENSITIVE_GRANTS).hasSize(3);
        // 涉敏卡与岗位并集互斥 (不预挂任何岗位)
        assertThat(BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.FULL_OPERATOR))
                .doesNotContainAnyElementsOf(SENSITIVE_GRANTS);
    }

    /** ADMIN: 通配行 → 43 点全绿. */
    @Test
    void admin_has_all_41_points_via_wildcard() {
        assertRoleMatrix(BuiltinRoles.ADMIN, PermissionCatalog.all().stream()
                .map(PermissionPoint::code).collect(Collectors.toSet()));
    }

    /** BASE: 恰好 4 点 (工作台 + 引用数据查询 + 自助两点). */
    @Test
    void base_has_exactly_four_grants() {
        assertRoleMatrix(BuiltinRoles.BASE, BASE_GRANTS);
    }

    /** OPS_READONLY: 自含 15 点 (12 个 :view + 引用数据 1 点 + 自助两点), 不经继承. */
    @Test
    void ops_readonly_is_self_contained() {
        assertRoleMatrix(BuiltinRoles.OPS_READONLY,
                BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.OPS_READONLY));
    }

    /** 7 个岗位角色: 直接授权 + BASE 4 点继承. */
    @Test
    void job_roles_inherit_base() {
        for (String role : List.of(BuiltinRoles.TERMINAL_OPERATOR, BuiltinRoles.FILE_OPERATOR,
                BuiltinRoles.ASSET_OPERATOR, BuiltinRoles.ACCOUNT_OPERATOR, BuiltinRoles.OPS_OPERATOR,
                BuiltinRoles.SERVICE_OPERATOR, BuiltinRoles.TASK_OPERATOR)) {
            Set<String> expected = new java.util.HashSet<>(BuiltinRoles.PRESET_GRANTS.get(role));
            expected.addAll(BASE_GRANTS);
            assertRoleMatrix(role, expected);
        }
    }

    /** FULL_OPERATOR: 8 岗位并集 36 点 (自含, 不经继承). */
    @Test
    void full_operator_has_34_points() {
        Set<String> expected = BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.FULL_OPERATOR);
        assertThat(expected).hasSize(36);
        assertRoleMatrix(BuiltinRoles.FULL_OPERATOR, expected);
    }

    /** SENSITIVE_DATA: 涉敏 3 点, 其余 40 点全否. */
    @Test
    void sensitive_data_has_exactly_three_grants() {
        assertRoleMatrix(BuiltinRoles.SENSITIVE_DATA, SENSITIVE_GRANTS);
    }

    /** 播种幂等: 再跑一遍行数不变 (重启幂等口径). */
    @Test
    void seed_is_idempotent() {
        Long roles = jdbc.queryForObject("SELECT COUNT(*) FROM sys_role", Long.class);
        Long policies = jdbc.queryForObject("SELECT COUNT(*) FROM sys_policy", Long.class);
        seedService.seedAll();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role", Long.class)).isEqualTo(roles);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_policy", Long.class)).isEqualTo(policies);
    }

    /** 关键不变量: 12 内置角色 / ADMIN 单行通配 / p 81 行 / r→r 继承 7 行 / 老角色行不存. */
    @Test
    void seed_shape_invariants() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE builtin=1", Long.class))
                .isEqualTo(12L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy WHERE policy_type='p' AND sub_code='r:ADMIN'",
                Long.class)).as("ADMIN 单行通配").isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT obj_code FROM sys_policy WHERE policy_type='p' AND sub_code='r:ADMIN'",
                String.class)).isEqualTo("*");
        long expectedP = 1 + BuiltinRoles.PRESET_GRANTS.values().stream().mapToLong(Set::size).sum();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_policy WHERE policy_type='p'", Long.class))
                .isEqualTo(expectedP);
        // r→r 继承 7 行 (岗位→BASE)
        List<String> edges = jdbc.queryForList(
                "SELECT CONCAT(g_subject, '->', g_role) FROM sys_policy"
                        + " WHERE policy_type='g' AND g_subject LIKE 'r:%'",
                String.class);
        assertThat(edges).hasSize(7).allMatch(e -> e.endsWith("->r:BASE"));
        // 老角色行必须不存在 (迁移段清理)
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_role WHERE code IN ('GUEST','USER','POWER_USER')", Long.class))
                .isZero();
    }

    private void assertRoleMatrix(String roleCode, Set<String> expectedTrue) {
        String userId = userByRole.get(roleCode).getId();
        for (PermissionPoint point : PermissionCatalog.all()) {
            String code = point.code();
            boolean expected = expectedTrue.contains(code);
            assertThat(enforcerHolder.enforce(userId, code))
                    .as("casbin: %s × %s (期望=%s)", roleCode, code, expected).isEqualTo(expected);
        }
    }
}
