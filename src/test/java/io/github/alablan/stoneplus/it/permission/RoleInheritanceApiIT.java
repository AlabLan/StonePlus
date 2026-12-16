package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 角色继承 API 集成测试 (v3 块3/块4, SPEC §0.2 V5/V6).
 * <p>
 * 覆盖: grants own/inherited 拆分 (inherited=父链 PUBLISHED 聚合, 标注最近来源;
 * r:ADMIN 通配不参与展示) / parents GET/PUT / 环检测 (43_048) /
 * ADMIN 锁定 (43_046 子侧 / 43_049 父侧) / ADMIN 授权拒写 (43_047).
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class RoleInheritanceApiIT extends IntegrationTestBase {

    @Autowired private ObjectMapper mapper;

    private String adminToken() throws Exception {
        createAdmin("admin1");
        return loginAndGetToken("admin1", "admin-pass-123");
    }

    @Test
    void grants_own_and_inherited_split() throws Exception {
        String token = adminToken();

        MvcResult result = mockMvc.perform(get("/admin/permission/roles/ASSET_OPERATOR/grants")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasDraft").value(false))
                // own = 岗位直接授权 (草稿口径); 不含 BASE 继承来的点
                .andExpect(jsonPath("$.data.permCodes", hasItem("host:edit")))
                .andExpect(jsonPath("$.data.permCodes", not(hasItem("workbench:view"))))
                .andReturn();

        JsonNode inherited = mapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("inherited");
        // 父链 = BASE 4 点, 全部标注来源 BASE (基础权限包, SPEC_OPTION_CHANNEL +option:read)
        assertThat(inherited).hasSize(4);
        for (JsonNode grant : inherited) {
            assertThat(grant.path("fromRoleCode").asText()).isEqualTo("BASE");
            assertThat(grant.path("fromRoleName").asText()).isEqualTo("基础权限包");
        }
        assertThat(inherited.findValuesAsText("permCode"))
                .containsExactlyInAnyOrder("workbench:view", "option:read", "auth:profile:edit", "auth:password:edit");
    }

    @Test
    void grants_of_admin_excludes_wildcard_from_inherited() throws Exception {
        String token = adminToken();

        mockMvc.perform(get("/admin/permission/roles/ADMIN/grants")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                // ADMIN own = 恰为单行通配
                .andExpect(jsonPath("$.data.permCodes.length()").value(1))
                .andExpect(jsonPath("$.data.permCodes[0]").value("*"))
                // ADMIN 不在任何父链 → inherited 恒空
                .andExpect(jsonPath("$.data.inherited").isArray())
                .andExpect(jsonPath("$.data.inherited").isEmpty());
    }

    @Test
    void update_admin_grants_rejected() throws Exception {
        String token = adminToken();

        mockMvc.perform(put("/admin/permission/roles/ADMIN/grants")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"permCodes\":[\"host:view\"]}"))
                .andExpect(jsonPath("$.code").value(43_047))
                .andExpect(jsonPath("$.message").value("超管授权不可编辑"));
    }

    @Test
    void parents_replace_roundtrip() throws Exception {
        String token = adminToken();

        // 初始: ASSET_OPERATOR → BASE
        mockMvc.perform(get("/admin/permission/roles/ASSET_OPERATOR/parents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parents[0].code").value("BASE"))
                .andExpect(jsonPath("$.data.parents[0].name").value("基础权限包"));

        // 清空父链 → inherited 随之清空
        mockMvc.perform(put("/admin/permission/roles/ASSET_OPERATOR/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parents").isEmpty());

        mockMvc.perform(get("/admin/permission/roles/ASSET_OPERATOR/grants")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.inherited").isEmpty());

        // 还原 (g 行直改直生效; 本用例独占 ASSET_OPERATOR 父链)
        mockMvc.perform(put("/admin/permission/roles/ASSET_OPERATOR/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[\"BASE\"]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parents[0].code").value("BASE"))
                .andExpect(jsonPath("$.data.parents.length()").value(1));
    }

    @Test
    void parents_cycle_rejected() throws Exception {
        String token = adminToken();

        // ASSET_OPERATOR → BASE 已存在; 反向设 BASE → ASSET_OPERATOR 即成环
        mockMvc.perform(put("/admin/permission/roles/BASE/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[\"ASSET_OPERATOR\"]}"))
                .andExpect(jsonPath("$.code").value(43_048));

        // 自环同样拒绝
        mockMvc.perform(put("/admin/permission/roles/BASE/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[\"BASE\"]}"))
                .andExpect(jsonPath("$.code").value(43_048));
    }

    @Test
    void parents_admin_chain_locked() throws Exception {
        String token = adminToken();

        mockMvc.perform(get("/admin/permission/roles/ADMIN/parents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(43_046));

        mockMvc.perform(put("/admin/permission/roles/ADMIN/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[\"BASE\"]}"))
                .andExpect(jsonPath("$.code").value(43_046));

        // ADMIN 也不可作为父被挂载
        mockMvc.perform(put("/admin/permission/roles/ASSET_OPERATOR/parents")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"parentCodes\":[\"ADMIN\"]}"))
                .andExpect(jsonPath("$.code").value(43_049));
    }
}
