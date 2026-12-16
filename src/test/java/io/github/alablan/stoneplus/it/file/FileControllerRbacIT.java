package io.github.alablan.stoneplus.it.file;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import java.util.List;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * FileController RBAC + 鉴权链路集成测试 (SPEC_FILE_MANAGEMENT §9.1).
 * <p>
 * 不触达真实远端主机 — 只验证:
 * <ul>
 *     <li>未登录 → AuthFilter 401</li>
 *     <li>零角色绑定 (PENDING) → 权限切面 403 (code 10_003, data.roles=[])</li>
 *     <li>USER 通过 RBAC 后进入业务校验 → host 不存在返回 30_000</li>
 *     <li>票据下载端点缺票据 → 401 (AuthFilter 票据分支拒绝)</li>
 *     <li>上传前同名预检 (V13.3) 与 upload 同口径: 未登录 401 / GUEST 403 / USER 过 RBAC 后进 scope 解析</li>
 * </ul>
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class FileControllerRbacIT extends IntegrationTestBase {

    @Test
    void unauthenticated_request_returns_401() throws Exception {
        mockMvc.perform(get("/files/list")
                        .param("hostId", "h1").param("accountId", "a1")
                        .param("scope", "HOST").param("path", "/tmp"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void guest_blocked_from_file_endpoints() throws Exception {
        createUser("alice", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("alice", "Pass1234");

        mockMvc.perform(get("/files/list")
                        .param("hostId", "h1").param("accountId", "a1")
                        .param("scope", "HOST").param("path", "/tmp")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }

    @Test
    void user_passes_rbac_and_hits_business_validation() throws Exception {
        createUser("bob", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("bob", "Pass1234");

        // RBAC 通过 → 进 scope 解析 → host 不存在 → 30_000
        mockMvc.perform(get("/files/list")
                        .param("hostId", "ghost-host").param("accountId", "ghost-account")
                        .param("scope", "HOST").param("path", "/tmp")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_000))
                .andExpect(jsonPath("$.message").value("主机不存在"));
    }

    @Test
    void download_without_ticket_or_header_returns_401() throws Exception {
        // 无票据无 header
        mockMvc.perform(get("/files/download"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));

        // 带无效票据 — 票据分支直接拒绝 (不区分不存在/过期/已用)
        mockMvc.perform(get("/files/download").param("ticket", "forged-ticket-value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void download_ticket_endpoint_still_requires_login() throws Exception {
        // 换票据端点本身走正常鉴权 — 未登录 401
        mockMvc.perform(get("/files/download-ticket")
                        .param("hostId", "h1").param("accountId", "a1")
                        .param("scope", "HOST").param("path", "/tmp/x.log"))
                .andExpect(status().isUnauthorized());
    }

    // ============== 上传前同名预检 (V13.3) ==============

    @Test
    void upload_precheck_unauthenticated_returns_401() throws Exception {
        mockMvc.perform(precheckRequest("h1", "a1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10_002));
    }

    @Test
    void upload_precheck_guest_blocked() throws Exception {
        createUser("carol", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("carol", "Pass1234");

        mockMvc.perform(precheckRequest("h1", "a1").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }

    @Test
    void upload_precheck_user_passes_rbac_then_hits_scope_resolution() throws Exception {
        createUser("dave", "Pass1234", List.of("FULL_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("dave", "Pass1234");

        // 预检与 upload 共用 scope 解析 — 同样在触达远端之前就报 30_000
        mockMvc.perform(precheckRequest("ghost-host", "ghost-account")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_000))
                .andExpect(jsonPath("$.message").value("主机不存在"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder precheckRequest(
            String hostId, String accountId) {
        return post("/files/upload-precheck")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"hostId":"%s","accountId":"%s","scope":"HOST","targetDir":"/tmp","names":["a.txt"]}
                        """.formatted(hostId, accountId));
    }
}
