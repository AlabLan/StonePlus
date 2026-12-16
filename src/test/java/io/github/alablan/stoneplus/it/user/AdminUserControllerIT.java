package io.github.alablan.stoneplus.it.user;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AdminUserController 集成测试 (SPEC §4.3).
 * <p>
 * 覆盖 admin 全套: 审批 (roles 多选) / 改 user / 强制下线 / 看登录日志 +
 * 自杀类异常 (USER_NOT_PENDING / USER_CANNOT_LOCK_SELF / USER_CANNOT_KICK_SELF / ROLE_CANNOT_REMOVE_OWN_ADMIN).
 * <p>
 * v3 (2026-11-04): user.role 列已废弃, PUT /admin/users/{id}/role 随之移除 —
 * 用户-角色绑定统一走 /admin/permission/users/{userId}/roles (g 行权威, 多角色);
 * 审批 body 为 {roles: string[]} (禁含 ADMIN), USER_CANNOT_APPROVE_TO_ADMIN 口径不变.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class AdminUserControllerIT extends IntegrationTestBase {

    @Test
    void approve_pending_user_assigns_roles() throws Exception {
        User admin = createAdmin("admin1");
        // v3: 注册用户零角色 (无 g 绑定), 角色由审批显式授予
        User pending = createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(post("/admin/users/" + pending.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roles\":[\"FULL_OPERATOR\",\"SENSITIVE_DATA\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roles", containsInAnyOrder("FULL_OPERATOR", "SENSITIVE_DATA")))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        User updated = userMapper.selectByUsername("alice");
        assertThat(updated.getStatus()).isEqualTo(UserStatus.ACTIVE);
        // 落库 g 绑定 (审批事件 AFTER_COMMIT 同步 assignRoles)
        Integer bound = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy WHERE policy_type='g' AND g_subject=?"
                        + " AND g_role IN ('r:FULL_OPERATOR','r:SENSITIVE_DATA')",
                Integer.class, "u:" + pending.getId());
        assertThat(bound).isEqualTo(2);
        admin.getId();   // keep linter happy
    }

    @Test
    void approve_with_admin_role_rejected() throws Exception {
        createAdmin("admin1");
        User pending = createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(post("/admin/users/" + pending.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roles\":[\"ADMIN\",\"FULL_OPERATOR\"]}"))
                .andExpect(jsonPath("$.code").value(40_021));
    }

    @Test
    void approve_non_pending_user_rejected() throws Exception {
        createAdmin("admin1");
        User active = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(post("/admin/users/" + active.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roles\":[\"SENSITIVE_DATA\"]}"))
                .andExpect(jsonPath("$.code").value(40_020));
    }

    @Test
    void approve_unknown_role_rejected() throws Exception {
        createAdmin("admin1");
        User pending = createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(post("/admin/users/" + pending.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roles\":[\"NO_SUCH_ROLE\"]}"))
                .andExpect(jsonPath("$.code").value(43_040));
    }

    @Test
    void admin_cannot_remove_own_admin_binding() throws Exception {
        // v3: 自杀保护随绑定接口迁移 — 移除自己全部 ADMIN 绑定被拒 (43_044)
        User admin = createAdmin("admin1");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(put("/admin/permission/users/" + admin.getId() + "/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roleCodes\":[\"FULL_OPERATOR\"]}"))
                .andExpect(jsonPath("$.code").value(43_044));

        Integer adminBinding = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy WHERE policy_type='g' AND g_subject=? AND g_role='r:ADMIN'",
                Integer.class, "u:" + admin.getId());
        assertThat(adminBinding).isEqualTo(1);
    }

    @Test
    void admin_can_bind_admin_role_via_permission_api() throws Exception {
        // v3: 审批链路禁 ADMIN, 但管理端绑定接口允许 (超管授权本就由 ADMIN 决策)
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(put("/admin/permission/users/" + alice.getId() + "/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"roleCodes\":[\"ADMIN\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roleCodes[0]").value("ADMIN"));
    }

    @Test
    void admin_cannot_lock_self() throws Exception {
        User admin = createAdmin("admin1");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(put("/admin/users/" + admin.getId())
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"status\":\"LOCKED\"}"))
                .andExpect(jsonPath("$.code").value(40_022));
    }

    @Test
    void admin_can_lock_other_user() throws Exception {
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(put("/admin/users/" + alice.getId())
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"status\":\"LOCKED\"}"))
                .andExpect(jsonPath("$.code").value(0));

        assertThat(userMapper.selectByUsername("alice").getStatus()).isEqualTo(UserStatus.LOCKED);
    }

    @Test
    void admin_reset_password_kicks_user_sessions() throws Exception {
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String aliceToken = loginAndGetToken("alice", "Pass1234");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        // admin 重置 alice 密码
        mockMvc.perform(put("/admin/users/" + alice.getId())
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"password\":\"NewPass5678\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // alice 旧 token 失效
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isUnauthorized());

        // alice 用新密码可登录
        String newAliceToken = loginAndGetToken("alice", "NewPass5678");
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + newAliceToken))
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.roles[0]").value("FULL_OPERATOR"));
    }

    @Test
    void admin_cannot_kick_self() throws Exception {
        User admin = createAdmin("admin1");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        // 从 user_session 拿 admin 自己的 sessionId
        String adminSessionId = jdbc.queryForObject(
                "SELECT id FROM user_session WHERE user_id = ? AND logout_at IS NULL LIMIT 1",
                String.class, admin.getId());

        mockMvc.perform(delete("/admin/sessions/" + adminSessionId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40_023));
    }

    @Test
    void admin_can_force_logout_other_session() throws Exception {
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String aliceToken = loginAndGetToken("alice", "Pass1234");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        String aliceSessionId = jdbc.queryForObject(
                "SELECT id FROM user_session WHERE user_id = ? AND logout_at IS NULL LIMIT 1",
                String.class, alice.getId());

        mockMvc.perform(delete("/admin/sessions/" + aliceSessionId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));

        // alice token 失效
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void admin_session_force_logout_is_idempotent() throws Exception {
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");
        // alice 登录一次拿到 sessionId, 然后立刻踢两次 (重复踢幂等)
        String aliceToken = loginAndGetToken("alice", "Pass1234");
        String aliceSessionId = jdbc.queryForObject(
                "SELECT id FROM user_session WHERE token = ?",
                String.class, aliceToken);

        // 第一次踢
        mockMvc.perform(delete("/admin/sessions/" + aliceSessionId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));

        // 重复踢: 不报错 (forceLogout WHERE logout_at IS NULL → 0 行受影响, 不抛)
        mockMvc.perform(delete("/admin/sessions/" + aliceSessionId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void non_admin_user_blocked_from_admin_endpoints() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        mockMvc.perform(get("/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles[0]").value("FULL_OPERATOR"));
    }

    @Test
    void list_active_sessions_returns_online() throws Exception {
        createAdmin("admin1");
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        loginAndGetToken("alice", "Pass1234");   // alice 一个活跃 session
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(get("/admin/sessions")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records").isArray())
                .andExpect(jsonPath("$.data.records[0].username").exists())
                .andExpect(jsonPath("$.data.records[0].roles").isArray());
    }

    @Test
    void list_login_logs_returns_history() throws Exception {
        createAdmin("admin1");
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        loginAndGetToken("alice", "Pass1234");                 // 1 条 success
        // 故意用错密码触发登录失败 (BusinessException 抛出, 但 logFailure 在 REQUIRES_NEW 事务已落库)
        assertThatThrownBy(() -> loginAndGetToken("alice", "WrongPass"))
                .isInstanceOf(io.github.alablan.stoneplus.common.exception.BusinessException.class);
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(get("/admin/login-logs?username=alice")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void list_login_logs_filtered_by_date_range() throws Exception {
        // SPEC §4.3: dateFrom/dateTo 半开区间过滤
        createAdmin("admin1");
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        loginAndGetToken("alice", "Pass1234");   // 1 条登录记录, login_at = NOW (UTC)
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        // 时间窗口包含当前 → 命中 1 条
        String fromInclusive = java.time.Instant.now().minusSeconds(60).toString();
        String toExclusive = java.time.Instant.now().plusSeconds(60).toString();
        mockMvc.perform(get("/admin/login-logs?username=alice&dateFrom=" + fromInclusive + "&dateTo=" + toExclusive)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1));

        // 时间窗口在过去 (1 小时前) → 命中 0 条
        String fromPast = java.time.Instant.now().minusSeconds(7200).toString();
        String toPast = java.time.Instant.now().minusSeconds(3600).toString();
        mockMvc.perform(get("/admin/login-logs?username=alice&dateFrom=" + fromPast + "&dateTo=" + toPast)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void admin_batch_kick_before_kicks_old_sessions_only() throws Exception {
        createAdmin("admin1");
        User alice = createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        User bob = createUser("bob", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String aliceToken = loginAndGetToken("alice", "Pass1234");
        String bobToken = loginAndGetToken("bob", "Pass1234");
        // admin 最后登录 — 自己的 session 是"新"的, 不应被批量踢出误伤
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        // 把 alice / bob 的 session login_at 改成 30 天前 (UTC 字面量, 与 UtcInstantTypeHandler 同格式)
        String oldLoginAt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(LocalDateTime.ofInstant(Instant.now().minus(Duration.ofDays(30)), ZoneOffset.UTC));
        jdbc.update("UPDATE user_session SET login_at = ? WHERE user_id = ?", oldLoginAt, alice.getId());
        jdbc.update("UPDATE user_session SET login_at = ? WHERE user_id = ?", oldLoginAt, bob.getId());

        // 批量踢出 7 天前颁发 (30 天前 → 应命中 alice + bob 共 2 条)
        mockMvc.perform(post("/admin/sessions/kick-before?olderThan=7d")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(2));

        // alice / bob 的 token 立即失效; admin 自己的新会话不受影响
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));

        // 落库: 被踢 session 写 logout_at + ADMIN_BATCH_KICK
        Integer kicked = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_session WHERE user_id IN (?, ?) AND logout_at IS NOT NULL AND logout_reason = 'ADMIN_BATCH_KICK'",
                Integer.class, alice.getId(), bob.getId());
        assertThat(kicked).isEqualTo(2);
    }

    @Test
    void admin_batch_kick_before_rejects_invalid_duration() throws Exception {
        createAdmin("admin1");
        String adminToken = loginAndGetToken("admin1", "admin-pass-123");

        // 0 / 负数 / 非时长格式 → 40_026, 不踢任何会话
        mockMvc.perform(post("/admin/sessions/kick-before?olderThan=0d")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40_026));
        mockMvc.perform(post("/admin/sessions/kick-before?olderThan=-5d")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40_026));
        mockMvc.perform(post("/admin/sessions/kick-before?olderThan=abc")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40_026));
        mockMvc.perform(post("/admin/sessions/kick-before")
                        .header("Authorization", "Bearer " + adminToken))
                // 缺参 → GlobalExceptionHandler 统一 200 + code=BAD_REQUEST(10_000)
                .andExpect(jsonPath("$.code").value(10_000));

        Integer active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_session WHERE logout_at IS NULL", Integer.class);
        assertThat(active).isEqualTo(1);
    }
}
