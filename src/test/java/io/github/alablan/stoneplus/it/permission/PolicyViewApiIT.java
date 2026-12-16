package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * GET /admin/permission/policy-view 端点测试 (Policy Inspector SPEC §5 — PolicyViewApiIT):
 * 200 形状 (VO JSON _display 嵌套) / 403 (无 admin:role:manage) / 401 (未登录).
 *
 * @author Yanglf
 */
@org.springframework.test.context.TestPropertySource(
        properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class PolicyViewApiIT extends IntegrationTestBase {

    @Test
    void policyView_adminGetsFullShape() throws Exception {
        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");

        mockMvc.perform(get("/admin/permission/policy-view")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                // model 段: PV3 模型驱动列
                .andExpect(jsonPath("$.data.model.policyTokens[0]").value("sub"))
                .andExpect(jsonPath("$.data.model.policyTokens[3]").value("eft"))
                .andExpect(jsonPath("$.data.model.requestTokens[0]").value("sub"))
                .andExpect(jsonPath("$.data.model.raw").exists())
                .andExpect(jsonPath("$.data.model.functions[0].name").value("permMatch"))
                // published.p + _display 嵌套
                .andExpect(jsonPath("$.data.published.p").isArray())
                .andExpect(jsonPath("$.data.published.p[0].sub").exists())
                .andExpect(jsonPath("$.data.published.p[0]._display.subKind").exists())
                .andExpect(jsonPath("$.data.published.p[0]._display.objWildcard").exists())
                // draft 二态: 无草稿 p=null, diff=null
                .andExpect(jsonPath("$.data.draft.hasDraft").value(false))
                .andExpect(jsonPath("$.data.draft.p").doesNotExist())
                .andExpect(jsonPath("$.data.diff").doesNotExist())
                // g 恒 PUBLISHED
                .andExpect(jsonPath("$.data.g").isArray())
                .andExpect(jsonPath("$.data.g[0].kind").exists());
    }

    @Test
    void policyView_zeroRoleUserForbidden() throws Exception {
        createUser("norole1", "pass-12345", List.of(), UserStatus.ACTIVE);
        String token = loginAndGetToken("norole1", "pass-12345");

        mockMvc.perform(get("/admin/permission/policy-view")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    @Test
    void policyView_unauthenticated() throws Exception {
        mockMvc.perform(get("/admin/permission/policy-view"))
                .andExpect(jsonPath("$.code").value(10_002));
    }
}
