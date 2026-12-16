package io.github.alablan.stoneplus.it.option;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OPTIONS 引用数据通道集成测试 (SPEC_OPTION_CHANNEL §4.4).
 * <p>
 * 核心断言:
 * <ul>
 *     <li>只绑 SERVICE_OPERATOR 的用户 (经 BASE 继承持 {@code option:read}) →
 *         {@code /options/host} 200, 且响应<b>不出现</b> cpuModel/serialNumber 等明细字段
 *         (白名单投影 fail-closed — 这正是 OPTIONS 通道与老 /host/list 的本质区别)</li>
 *     <li>{@code /options/account?hostId=} 200 (取代 /accounts/dict)</li>
 *     <li>未声明的 filter → 400 语义 (HTTP 200 + code=BAD_REQUEST(10_000), 仓库既定响应约定)</li>
 *     <li>{@code /options} 目录含 10 个 type (V32 增 topo-cluster / topo-service,
 *         V35 增 topo-domain, V36 增 release-artifact)</li>
 *     <li>零绑定用户 → 403 ({@code option:read} 不裸奔)</li>
 * </ul>
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class OptionApiIT extends IntegrationTestBase {

    @Test
    void service_operator_can_query_host_options_without_detail_fields() throws Exception {
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");
        Host host = createHost("192.168.9.1");

        mockMvc.perform(get("/options/host").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[0].id").value(host.getId()))
                .andExpect(jsonPath("$.data[0].label").value("192.168.9.1"))
                .andExpect(jsonPath("$.data[0].status").value("UNVERIFIED"))
                // 白名单 fail-closed: 明细字段绝不出现
                .andExpect(jsonPath("$.data[0].cpuModel").doesNotExist())
                .andExpect(jsonPath("$.data[0].serialNumber").doesNotExist())
                .andExpect(jsonPath("$.data[0].cpuPhysicalCores").doesNotExist())
                .andExpect(jsonPath("$.data[0].attrs.cpuModel").doesNotExist())
                .andExpect(jsonPath("$.data[0].attrs.serialNumber").doesNotExist());
    }

    @Test
    void service_operator_can_query_account_options_with_host_id() throws Exception {
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");
        HostAccount account = createAccount("192.168.9.2", "svcuser", AccountType.NORMAL);

        mockMvc.perform(get("/options/account")
                        .param("hostId", account.getHostId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[0].id").value(account.getId()))
                .andExpect(jsonPath("$.data[0].label").value("svcuser"))
                .andExpect(jsonPath("$.data[0].subLabel").value("192.168.9.2"))
                .andExpect(jsonPath("$.data[0].attrs.hostId").value(account.getHostId()))
                // 敏感字段 fail-closed
                .andExpect(jsonPath("$.data[0].password").doesNotExist())
                .andExpect(jsonPath("$.data[0].attrs.password").doesNotExist());
    }

    @Test
    void unknown_filter_returns_bad_request_code() throws Exception {
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");

        mockMvc.perform(get("/options/host")
                        .param("foo", "bar")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())   // 仓库既定约定: 业务错误 HTTP 200 + body code (GlobalExceptionHandler)
                .andExpect(jsonPath("$.code").value(10_000))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("不支持的筛选参数")));
    }

    @Test
    void catalog_contains_all_ten_types() throws Exception {
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");

        mockMvc.perform(get("/options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(10))
                .andExpect(jsonPath("$.data[*].type").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "host", "account", "host-label", "account-label", "process-label", "process",
                        "topo-cluster", "topo-service", "topo-domain", "release-artifact")))
                .andExpect(jsonPath("$.data[0].cap").value(1000));
    }

    @Test
    void topo_service_option_filters_by_domain_and_carries_domain_attrs() throws Exception {
        // 域切片 (SPEC_SERVICE_DOMAIN): domainId filter 只命中归属该域的服务集;
        // 未归属服务集不属于任何域, 不命中。attrs 带归属 (前端按域收敛候选)。
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");

        String domainBody = mockMvc.perform(
                        post("/topo/domains").header("Authorization", "Bearer " + token)
                                .contentType("application/json")
                                .content("{\"name\":\"域A-option\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String domainId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(domainBody).at("/data/id").asText();
        String domainBody2 = mockMvc.perform(
                        post("/topo/domains").header("Authorization", "Bearer " + token)
                                .contentType("application/json")
                                .content("{\"name\":\"域B-option\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String domainId2 = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(domainBody2).at("/data/id").asText();

        String svcA = "dom-opt-svc-" + System.nanoTime();
        String svcB = "dom-opt-svc-b-" + System.nanoTime();
        // 建服务集时直接归属 (domainId 字段)
        mockMvc.perform(post("/topo/services").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"" + svcA + "\",\"category\":\"APP\",\"domainId\":\""
                                + domainId + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/topo/services").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"" + svcB + "\",\"category\":\"APP\",\"domainId\":\""
                                + domainId2 + "\"}"))
                .andExpect(status().isOk());
        String idA = findServiceIdByName(token, svcA);

        // domainId=域A → 只返回 svcA; 域B 的与未归属的不出现
        String body = mockMvc.perform(get("/options/topo-service")
                        .param("domainId", domainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        List<String> labels = new java.util.ArrayList<>();
        for (var n : new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).at("/data")) {
            labels.add(n.at("/label").asText());
        }
        org.assertj.core.api.Assertions.assertThat(labels).contains(svcA).doesNotContain(svcB);
        // attrs 带归属
        mockMvc.perform(get("/options/topo-service")
                        .param("domainId", domainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data[?(@.label=='" + svcA + "')].attrs.domainId")
                        .value(domainId));

        // NONE 特殊值 (2026-11-24 增强: 建包/建发版单选「未归属」) → 只出未归属服务集
        // (svcC 建时不带 domainId); 归属域 A/B 的不出现
        String svcC = "dom-opt-svc-none-" + System.nanoTime();
        mockMvc.perform(post("/topo/services").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"" + svcC + "\",\"category\":\"APP\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/options/topo-service")
                        .param("domainId", "NONE")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data[?(@.label=='" + svcC + "')]").exists())
                .andExpect(jsonPath("$.data[?(@.label=='" + svcA + "')]").doesNotExist())
                .andExpect(jsonPath("$.data[?(@.label=='" + svcB + "')]").doesNotExist());

        // 未声明的 filter 仍然拦截 (domainId 已进白名单, 换个未知名验证 fail-closed 不变)
        mockMvc.perform(get("/options/topo-service")
                        .param("foo", "bar")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_000));
    }

    private String findServiceIdByName(String token, String name) throws Exception {
        String body = mockMvc.perform(get("/options/topo-service")
                        .param("keyword", name)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(body).at("/data/0/id").asText();
    }

    @Test
    void topo_cluster_option_tolerates_null_env() throws Exception {
        // 回归 2026-11-08 线上 NPE: topo_cluster.env 可空, attrs 曾塞 env=null 值
        // → OptionItemVO 的 Map.copyOf 拒 null 值直接炸 /options/topo-cluster。
        // 修复后 VO 剔除 null 值条目 + provider 条件 put, 未填 env 的集群必须正常返回。
        createUser("svc", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        String token = loginAndGetToken("svc", "Pass1234");

        mockMvc.perform(post("/topo/clusters").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"无环境集群\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(get("/options/topo-cluster").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].id").isNotEmpty())
                .andExpect(jsonPath("$.data[0].label").value("无环境集群"))
                // env 未填 → 键整体不出现 (与 "未填" 语义等价, 前端 attrs.env ?? undefined)
                .andExpect(jsonPath("$.data[0].attrs.env").doesNotExist());
    }

    @Test
    void zero_role_user_blocked_by_option_read() throws Exception {
        // 零角色绑定 → 403 (回归 option:read 不裸奔)
        createUser("nobody", "Pass1234", List.of(), UserStatus.PENDING_APPROVAL);
        String token = loginAndGetToken("nobody", "Pass1234");

        mockMvc.perform(get("/options/host").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003))
                .andExpect(jsonPath("$.data.roles").isArray())
                .andExpect(jsonPath("$.data.roles").isEmpty());
    }
}
