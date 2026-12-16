package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.support.IntegrationTestBase;
import java.util.List;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link io.github.alablan.stoneplus.schedule.controller.ScheduledTaskController} RBAC IT
 * (显式开 AuthFilter + 权限切面).
 * <p>
 * 类级权限点注解按角色档 {ADMIN, USER, POWER_USER} 拒 GUEST; 未登录 401.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class ScheduledTaskControllerIT extends IntegrationTestBase {

    private static final String CREATE_BODY = """
            {
              "name": "定时检查",
              "opName": "checkSsh",
              "targetFilter": {"mode": "ALL"},
              "cronExpression": "0 0 3 * * ?",
              "timezone": "Asia/Shanghai"
            }
            """;

    @Test
    @DisplayName("未登录 -> 401")
    void unauthenticatedRejected() throws Exception {
        mockMvc.perform(get("/scheduled-tasks/operations"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("零角色绑定 → 403 (schedule 权限点未授, data.roles=[])")
    void guestRejected() throws Exception {
        createUser("guest1", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("guest1", "Pass1234");

        mockMvc.perform(get("/scheduled-tasks/operations")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }

    @Test
    @DisplayName("OPS_OPERATOR 可创建调度 (schedule:operate) + creator=username 落库")
    void userCanCreate() throws Exception {
        createUser("ops1", "Pass1234", List.of("OPS_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("ops1", "Pass1234");

        mockMvc.perform(post("/scheduled-tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(CREATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.creator").value("ops1"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.nextFireTime").isNotEmpty());
    }

    @Test
    @DisplayName("GET /operations 返回注册 op 列表")
    void operationsList() throws Exception {
        createUser("ops2", "Pass1234", List.of("OPS_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("ops2", "Pass1234");

        mockMvc.perform(get("/scheduled-tasks/operations")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray());
    }
}
