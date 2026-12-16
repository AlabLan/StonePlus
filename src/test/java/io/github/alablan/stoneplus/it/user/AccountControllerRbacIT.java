package io.github.alablan.stoneplus.it.user;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AccountController 明文密码 RBAC 集成测试 (SPEC §1.2 + §8.2, v3 角色体系改写).
 * <p>
 * 覆盖 plain-password 接口的角色矩阵:
 * <ul>
 *     <li>ADMIN (通配) / SENSITIVE_DATA (涉敏卡含 account:password:view) → 200</li>
 *     <li>FULL_OPERATOR (无涉敏点) → 403 (data.roles=["FULL_OPERATOR"])</li>
 *     <li>零角色绑定 (PENDING) → 403 (data.roles=[])</li>
 *     <li>未登录 → 401</li>
 * </ul>
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class AccountControllerRbacIT extends IntegrationTestBase {

    @Test
    void admin_can_query_plain_password() throws Exception {
        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");
        var account = createAccount("192.168.1.1", "testuser", AccountType.NORMAL);

        mockMvc.perform(get("/accounts/" + account.getId() + "/plain-password")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("testuser"));
    }

    @Test
    void sensitive_card_can_query_plain_password() throws Exception {
        createUser("alice", "Pass1234", List.of("SENSITIVE_DATA"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");
        var account = createAccount("192.168.1.1", "testuser", AccountType.NORMAL);

        mockMvc.perform(get("/accounts/" + account.getId() + "/plain-password")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void full_operator_blocked_from_plain_password() throws Exception {
        createUser("alice", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");
        var account = createAccount("192.168.1.1", "testuser", AccountType.NORMAL);

        mockMvc.perform(get("/accounts/" + account.getId() + "/plain-password")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles[0]").value("FULL_OPERATOR"))
                .andExpect(jsonPath("$.message").value("当前角色暂未包含此功能, 如需使用请联系管理员开通"));
    }

    @Test
    void zero_roles_blocked_from_business_controllers() throws Exception {
        createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("alice", "Pass1234");

        // 无角色绑定调任何业务 Controller 都 403 (data.roles=[])
        // (/host/list 已随 SPEC_OPTION_CHANNEL 收 OPTIONS 通道删除, 改用 /host/page)
        mockMvc.perform(get("/host/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty())
                .andExpect(jsonPath("$.message")
                        .value("您当前未绑定任何角色, 请联系管理员审批/分配角色后重试"));

        mockMvc.perform(get("/accounts").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    @Test
    void unauthenticated_request_returns_401() throws Exception {
        var account = createAccount("192.168.1.1", "testuser", AccountType.NORMAL);

        mockMvc.perform(get("/accounts/" + account.getId() + "/plain-password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void sensitive_card_blocked_from_admin_endpoints() throws Exception {
        createUser("alice", "Pass1234", List.of("SENSITIVE_DATA"), UserStatus.ACTIVE);
        String token = loginAndGetToken("alice", "Pass1234");

        mockMvc.perform(get("/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles[0]").value("SENSITIVE_DATA"))
                .andExpect(jsonPath("$.message").value("当前角色暂未包含此功能, 如需使用请联系管理员开通"));
    }
}
