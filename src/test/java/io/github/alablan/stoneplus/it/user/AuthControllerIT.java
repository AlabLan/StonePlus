package io.github.alablan.stoneplus.it.user;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AuthController 集成测试 (SPEC §4.1 / §4.2).
 * <p>
 * 覆盖注册 / 登录 / me / logout / 改密 / 改 profile 全流程, 含失败原因 / session 踢出.
 * <p>
 * v3 (2026-11-04): user.role 列退役 — 注册即"零角色 (无 g 绑定) + PENDING";
 * 契约字段 role → roles: string[] (403 data.currentRole → data.roles).
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class AuthControllerIT extends IntegrationTestBase {

    @Autowired private ObjectMapper mapper;

    @Test
    void register_creates_user_with_no_roles_pending() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType("application/json")
                        .content("""
                                {"username":"alice","password":"Pass1234","email":"alice@test.local","phone":"13900000001"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.role").doesNotExist())   // v3: role 字段整体退役
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));

        User created = userMapper.selectByUsername("alice");
        assertThat(created).isNotNull();
        assertThat(created.getStatus()).isEqualTo(UserStatus.PENDING_APPROVAL);
        // v3: 注册不再绑定任何角色 (g 行零条), 角色由审批显式授予
        Integer gRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy WHERE policy_type='g' AND g_subject=?",
                Integer.class, "u:" + created.getId());
        assertThat(gRows).isZero();
        // password_hash 是 BCrypt 60 字符, 不存明文
        assertThat(created.getPasswordHash()).hasSize(60).startsWith("$2a$");
    }

    @Test
    void register_duplicate_username_returns_40_001() throws Exception {
        createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);

        mockMvc.perform(post("/auth/register")
                        .contentType("application/json")
                        .content("""
                                {"username":"alice","password":"Pass1234","email":"bob@test.local","phone":"13900000002"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40_001));
    }

    @Test
    void register_weak_password_returns_40_011() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType("application/json")
                        .content("""
                                {"username":"weakuser","password":"123","email":"w@test.local","phone":"13900000003"}
                                """))
                .andExpect(jsonPath("$.code").value(10_001));   // bean validation 触发 VALIDATION_ERROR
    }

    @Test
    void register_lowercase_email_in_db() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType("application/json")
                        .content("""
                                {"username":"eetest","password":"Pass1234","email":"Alice@Test.LOCAL","phone":"13900000004"}
                                """))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(userMapper.selectByEmail("alice@test.local")).isNotNull();
    }

    @Test
    void login_success_returns_token_and_logs_success() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);

        mockMvc.perform(post("/auth/login")
                        .contentType("application/json")
                        .content("{\"username\":\"alice\",\"password\":\"Pass1234\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").exists())
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles[0]").value("FULL_OPERATOR"));

        // 登录日志写入 (success=1)
        long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_login_log WHERE username='alice' AND success=1",
                Long.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void login_wrong_password_returns_401_unified_message() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);

        mockMvc.perform(post("/auth/login")
                        .contentType("application/json")
                        .content("{\"username\":\"alice\",\"password\":\"WrongPass\"}"))
                .andExpect(jsonPath("$.code").value(10_002))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));   // 防枚举

        long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_login_log WHERE username='alice' AND success=0 AND failure_reason='PASSWORD_INCORRECT'",
                Long.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void login_unknown_user_logs_user_not_found() throws Exception {
        mockMvc.perform(post("/auth/login")
                        .contentType("application/json")
                        .content("{\"username\":\"ghost\",\"password\":\"any\"}"))
                .andExpect(jsonPath("$.code").value(10_002))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));

        long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_login_log WHERE username='ghost' AND failure_reason='USER_NOT_FOUND'",
                Long.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void change_password_kicks_all_sessions() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token1 = loginAndGetToken("alice", "Pass1234");
        String token2 = loginAndGetToken("alice", "Pass1234");

        // 改密
        mockMvc.perform(put("/auth/password")
                        .header("Authorization", "Bearer " + token1)
                        .contentType("application/json")
                        .content("{\"oldPassword\":\"Pass1234\",\"newPassword\":\"NewPass1234\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 两个 token 都失效
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token1))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token2))
                .andExpect(status().isUnauthorized());

        // 用新密码能登录
        String newToken = loginAndGetToken("alice", "NewPass1234");
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + newToken))
                .andExpect(jsonPath("$.data.username").value("alice"));
    }

    @Test
    void change_password_wrong_old_password_returns_40_040() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        mockMvc.perform(put("/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"oldPassword\":\"WrongOld\",\"newPassword\":\"NewPass1234\"}"))
                .andExpect(jsonPath("$.code").value(40_040));
    }

    @Test
    void pending_user_with_no_roles_cannot_change_password() throws Exception {
        // v3: PENDING 零绑定用户放行登录, 但天然零权限 → 403 + roles=[]
        createUser("guest1", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("guest1", "Pass1234");

        mockMvc.perform(put("/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"oldPassword\":\"Pass1234\",\"newPassword\":\"NewPass1234\"}"))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.message").value("您当前未绑定任何角色, 请联系管理员审批/分配角色后重试"))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }

    @Test
    void logout_idempotent() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        // 第一次 logout 成功
        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        // 第二次 logout: AuthFilter 已检测到 session.logout_at IS NOT NULL → 401 (幂等 — Filter 层兜底)
        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void update_profile_kicks_sessions() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        mockMvc.perform(put("/auth/profile")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"email\":\"alice-new@test.local\",\"phone\":\"13900000099\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 旧 token 失效
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        // email 实际写入 lowercase
        User updated = userMapper.selectByUsername("alice");
        assertThat(updated.getEmail()).isEqualTo("alice-new@test.local");
        assertThat(updated.getPhone()).isEqualTo("13900000099");
    }

    @Test
    void getMe_returns_current_user() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        MvcResult result = mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles[0]").value("FULL_OPERATOR"))
                .andReturn();
        JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.path("data").path("lastLoginAt").isNull()).isFalse();   // 登录后填值, 非 null
    }
}
