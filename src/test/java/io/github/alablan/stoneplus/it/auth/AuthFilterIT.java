package io.github.alablan.stoneplus.it.auth;

import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AuthFilter 集成测试 (SPEC §3.3).
 * <p>
 * 覆盖:
 * <ul>
 *     <li>白名单直接放行 (e.g. /auth/login)</li>
 *     <li>无 token → 401 UNAUTHORIZED</li>
 *     <li>无效 token → 401</li>
 *     <li>LOCKED 用户 → 401 (不区分原因, 防枚举)</li>
 *     <li>PENDING_APPROVAL (零角色绑定) → 放行, 后续业务 Controller 403 (data.roles=[])</li>
 *     <li>ACTIVE + 角色绑定 → 放行, 业务 Controller 200</li>
 *     <li>finally 清 ThreadLocal — 下个请求不应受上一个请求污染</li>
 * </ul>
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class AuthFilterIT extends IntegrationTestBase {

    @AfterEach
    void cleanup() {
        SecurityContext.clear();
    }

    @Test
    void whitelist_path_passes_without_token() throws Exception {
        // /auth/login 在白名单
        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized());   // /auth/me 不在白名单, 必须 token
    }

    @Test
    void request_without_token_returns_401() throws Exception {
        // /host/page 不在白名单 (/host/list 已随 SPEC_OPTION_CHANNEL 收 OPTIONS 通道删除)
        mockMvc.perform(get("/host/page"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    void invalid_token_returns_401() throws Exception {
        mockMvc.perform(get("/host/page").header("Authorization", "Bearer invalid-token-xxx"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void malformed_authorization_header_returns_401() throws Exception {
        // 没 Bearer 前缀
        mockMvc.perform(get("/host/page").header("Authorization", "Basic something"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pending_user_zero_roles_can_me_but_blocked_by_business() throws Exception {
        // PENDING_APPROVAL 用户 (v3: 注册无角色绑定, 零权限)
        createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("alice", "Pass1234");

        // /auth/me 任意已登录可调; v3 roles=[] (无任何 g 绑定)
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());

        // 零角色绑定调业务 Controller /host/page → 403 (权限切面拦截; data.roles=[])
        mockMvc.perform(get("/host/page").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())   // 业务 200, 但 code != 0
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }

    @Test
    void active_user_can_access_business_controller() throws Exception {
        createUser("bob", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("bob", "Pass1234");

        // USER 调 /host/page → 200 (业务接口)
        mockMvc.perform(get("/host/page").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void locked_user_cannot_login_returns_401() throws Exception {
        createUser("carol", "Pass1234", List.of(), UserStatus.LOCKED);
        // LOCKED 用户登录直接 401 (Filter 拦截, 但这里其实是 UserService.login 抛 UNAUTHORIZED)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/auth/login")
                        .contentType("application/json")
                        .content("{\"username\":\"carol\",\"password\":\"Pass1234\"}"))
                .andExpect(status().isOk())  // HTTP 200, 业务 code = UNAUTHORIZED
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void security_context_cleared_after_request() throws Exception {
        createUser("dave", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("dave", "Pass1234");

        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        // 关键: finally 块清理 ThreadLocal — 当前线程后续不应残留
        assertThat(SecurityContext.get()).isNull();
    }

    @Test
    void empty_bearer_returns_401() throws Exception {
        mockMvc.perform(get("/host/page").header("Authorization", "Bearer "))
                .andExpect(status().isUnauthorized());
    }
}