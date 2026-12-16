package io.github.alablan.stoneplus.it.topology;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessLabelRelation;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelRelationMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 服务拓扑 API 集成测试 (RBAC 开启, SPEC_SERVICE_TOPOLOGY).
 * <p>
 * 核心断言: SERVICE_OPERATOR 全生命周期 (建集群/服务 → bind → 改绑 → 补挂/移除 →
 * overview → 拦截码 → 解绑 → 删除成功); 单删纳管被 30_089 拦截; 主机删除静默
 * 级联清理拓扑绑定; FILE_OPERATOR 403.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class TopologyApiIT extends IntegrationTestBase {

    @Autowired private ObjectMapper mapper;
    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ProcessLabelRelationMapper labelRelationMapper;
    @Autowired private IHostService hostService;

    private String token;

    // ---- 造数工具 ----

    private void loginAsServiceOperator() throws Exception {
        createUser("svc-topo", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("svc-topo", "Pass1234");
    }

    private String postJson(String url, Object body) throws Exception {
        return mockMvc.perform(post(url).header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
    }

    private String dataId(String responseBody) throws Exception {
        return mapper.readTree(responseBody).at("/data/id").asText();
    }

    private Host host;
    private HostAccount account;

    private ProcessManaged createProcess(String name, String deployPath) {
        ProcessManaged p = new ProcessManaged();
        p.setHostId(host.getId());
        p.setAccountId(account.getId());
        p.setName(name);
        p.setEntryMode(ProcessEntryMode.RUNNING);
        p.setDeployPath(deployPath);
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        processManagedMapper.insert(p);
        return p;
    }

    // ---- 用例 ----

    @Test
    void cluster_and_service_crud_with_interceptions() throws Exception {
        loginAsServiceOperator();
        String clusterId = dataId(postJson("/topo/clusters",
                java.util.Map.of("name", "集群A", "env", "PROD", "description", "生产集群")));
        // 重名 → 30_153
        mockMvc.perform(post("/topo/clusters").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content("{\"name\":\"集群A\"}"))
                .andExpect(jsonPath("$.code").value(30_153));

        String serviceId = dataId(postJson("/topo/services",
                java.util.Map.of("name", "order-service", "category", "APP")));
        mockMvc.perform(post("/topo/services").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of("name", "order-service", "category", "DB"))))
                .andExpect(jsonPath("$.code").value(30_154));

        mockMvc.perform(get("/topo/clusters/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].memberCount").value(0));

        // 未绑定的服务可直接删
        mockMvc.perform(delete("/topo/services/" + serviceId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(get("/topo/overview").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.clusters.length()").value(1))
                .andExpect(jsonPath("$.data.services.length()").value(0))
                .andExpect(jsonPath("$.data.boundCount").value(0));

        // 集群无成员可删
        mockMvc.perform(delete("/topo/clusters/" + clusterId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void bind_rebind_membership_overview_lifecycle() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.0.1");
        account = createAccount("10.9.0.1", "appuser", AccountType.NORMAL);
        Host host2 = createHost("10.9.0.2");
        HostAccount account2 = createAccount("10.9.0.2", "appuser2", AccountType.NORMAL);
        ProcessManaged p1 = createProcess("order-service", "/app/order");
        ProcessManaged p2 = new ProcessManaged();
        p2.setHostId(host2.getId());
        p2.setAccountId(account2.getId());
        p2.setName("order-service");
        p2.setEntryMode(ProcessEntryMode.RUNNING);
        p2.setDeployPath("/app/order");
        p2.setBusinessState(ProcessBusinessState.ACTIVE);
        processManagedMapper.insert(p2);

        String clusterA = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群A", "env", "PROD")));
        String clusterB = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群B", "env", "TEST")));
        String svc1 = dataId(postJson("/topo/services", java.util.Map.of("name", "order-service", "category", "APP")));
        String svc2 = dataId(postJson("/topo/services", java.util.Map.of("name", "user-service", "category", "APP")));

        // 1. 批量绑定 p1 + p2 → (order-service, 集群A)
        String bindResp = postJson("/topo/instances/bind",
                java.util.Map.of("processIds", List.of(p1.getId(), p2.getId()), "serviceId", svc1,
                        "clusterIds", List.of(clusterA)));
        assertThat(mapper.readTree(bindResp).at("/data/accepted").size()).isEqualTo(2);

        // 2. 重复绑定 p1 → 全部被跳过 → 400 语义 (10_001)
        mockMvc.perform(post("/topo/instances/bind").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(
                                java.util.Map.of("processIds", List.of(p1.getId()), "serviceId", svc2))))
                .andExpect(jsonPath("$.code").value(10_001))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("全部被跳过")));

        // 3. 候选列表: 已绑行照常展示 (绑定即巡检)
        mockMvc.perform(get("/topo/instances/candidates").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].id").isNotEmpty())
                .andExpect(jsonPath("$.data.records[0].serviceName").value("order-service"))
                .andExpect(jsonPath("$.data.records[0].clusterNames[0]").value("集群A"))
                .andExpect(jsonPath("$.data.records[0].ip").exists())
                .andExpect(jsonPath("$.data.records[0].deployPath").value("/app/order"));
        mockMvc.perform(get("/topo/instances/candidates")
                        .param("bound", "false").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/topo/instances/candidates")
                        .param("keyword", "10.9.0.2").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].ip").value("10.9.0.2"));

        // 4. 改绑 p1 → user-service (集群成员关系不动)
        String instanceId = mapper.readTree(mockMvc.perform(get("/topo/instances/candidates")
                        .param("keyword", "10.9.0.1").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).at("/data/records/0/id").asText();
        mockMvc.perform(put("/topo/instances/" + instanceId).header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of("serviceId", svc2))))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/topo/instances/page").param("serviceId", svc2)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1));

        // 5. 补挂集群B (共享) → overview: p1(svc2) 挂 A+B, p2(svc1) 挂 A → 3 个格子
        postJson("/topo/instances/" + instanceId + "/clusters",
                java.util.Map.of("clusterIds", List.of(clusterB)));
        String overviewBody = mockMvc.perform(get("/topo/overview").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.boundCount").value(2))
                .andExpect(jsonPath("$.data.services.length()").value(2))
                .andExpect(jsonPath("$.data.cells.length()").value(3))
                .andReturn().getResponse().getContentAsString();
        // 按 id 找 svc2 行 (serviceRows 按 category+name 排序, 不假设下标); total = 该服务实例数 (仅 p1)
        JsonNode svc2Row = mapper.readTree(overviewBody).at("/data/services").get(0);
        for (JsonNode row : mapper.readTree(overviewBody).at("/data/services")) {
            if (svc2.equals(row.get("id").asText())) {
                svc2Row = row;
            }
        }
        assertThat(svc2Row.get("id").asText()).isEqualTo(svc2);
        assertThat(svc2Row.get("total").asLong()).isEqualTo(1);
        // 幂等: 再挂一次不报错也不重复
        postJson("/topo/instances/" + instanceId + "/clusters",
                java.util.Map.of("clusterIds", List.of(clusterB)));
        // 6. 移除集群B 成员 → 再移一次 30_159
        mockMvc.perform(delete("/topo/instances/" + instanceId + "/clusters/" + clusterB)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(delete("/topo/instances/" + instanceId + "/clusters/" + clusterB)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_159));

        // 7. 删除拦截: 集群A 仍有成员 (p2) → 30_155; user-service 仍有绑定 → 30_156
        mockMvc.perform(delete("/topo/clusters/" + clusterA).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_155))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("集群A")));
        mockMvc.perform(delete("/topo/services/" + svc2).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_156));

        // 8. 解绑后拦截解除
        postJson("/topo/instances/unbind", java.util.Map.of("instanceIds", List.of(instanceId)));
        mockMvc.perform(get("/topo/instances/page").param("bound", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(delete("/topo/services/" + svc2).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void process_delete_intercepted_and_host_cascade_cleans_topology() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.1.1");
        account = createAccount("10.9.1.1", "appuser", AccountType.NORMAL);
        ProcessManaged p1 = createProcess("order-service", "/app/order");

        String svcId = dataId(postJson("/topo/services", java.util.Map.of("name", "order-service", "category", "APP")));
        String bindResp = postJson("/topo/instances/bind",
                java.util.Map.of("processIds", List.of(p1.getId()), "serviceId", svcId,
                        "clusterIds", List.of()));
        assertThat(mapper.readTree(bindResp).at("/data/accepted").size()).isEqualTo(1);
        String instanceId = mapper.readTree(mockMvc.perform(get("/topo/instances/page")
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).at("/data/records/0/id").asText();

        // 单删纳管被拓扑拦截 (30_089), 摘要含服务名
        mockMvc.perform(delete("/process/" + p1.getId()).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_089))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("order-service")));

        // 解绑后可删
        postJson("/topo/instances/unbind", java.util.Map.of("instanceIds", List.of(instanceId)));
        mockMvc.perform(delete("/process/" + p1.getId()).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));

        // 主机删除级联 → 拓扑绑定静默清理 (SERVICE_OPERATOR 无 host:edit, 走 service 层直调)
        ProcessManaged p2 = createProcess("user-service", "/app/user");
        postJson("/topo/instances/bind",
                java.util.Map.of("processIds", List.of(p2.getId()), "serviceId", svcId,
                        "clusterIds", List.of()));
        hostService.delete(host.getId());
        mockMvc.perform(get("/topo/instances/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void directory_count_columns_and_processIds_reverse_lookup() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.2.1");
        account = createAccount("10.9.2.1", "appuser", AccountType.NORMAL);
        ProcessManaged p1 = createProcess("order-service", "/app/order");
        ProcessManaged p2 = createProcess("order-worker", "/app/order-2");
        ProcessManaged p3 = createProcess("user-service", "/app/user");

        String clusterA = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群A", "env", "PROD")));
        String svc1 = dataId(postJson("/topo/services", java.util.Map.of("name", "order-service", "category", "APP")));

        // p1 → svc1 + 集群A; p2 → 仅 svc1 (未指定集群); p3 保持未加入
        postJson("/topo/instances/bind", java.util.Map.of("processIds", List.of(p1.getId()),
                "serviceId", svc1, "clusterIds", List.of(clusterA)));
        postJson("/topo/instances/bind", java.util.Map.of("processIds", List.of(p2.getId()),
                "serviceId", svc1, "clusterIds", List.of()));

        // 集群目录列: memberCount=1, serviceCount=1 (distinct 服务集)
        mockMvc.perform(get("/topo/clusters/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[0].memberCount").value(1))
                .andExpect(jsonPath("$.data.records[0].serviceCount").value(1));
        // 服务集目录列: instanceCount=2, clusterCount=1 (distinct 集群), unclusteredCount=1 (未指定集群)
        mockMvc.perform(get("/topo/services/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[0].instanceCount").value(2))
                .andExpect(jsonPath("$.data.records[0].clusterCount").value(1))
                .andExpect(jsonPath("$.data.records[0].unclusteredCount").value(1));

        // 身份字段透传 (已运行 / 监听端口列, 口径同通用服务清单): 写入后分页原样带出
        ProcessManaged p1e = processManagedMapper.selectById(p1.getId());
        p1e.setProcessStartTime(java.time.Instant.now());
        p1e.setListeningPortsJson("[{\"ip\":\"10.9.2.1\",\"port\":8080}]");
        processManagedMapper.updateById(p1e);
        mockMvc.perform(get("/topo/instances/page").param("bound", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[0].processName").value("order-service"))
                .andExpect(jsonPath("$.data.records[0].processStartTime").isNotEmpty())
                .andExpect(jsonPath("$.data.records[0].listeningPorts[0].port").value(8080));

        // bound 三态: 不传=全部 (批量加入页「全部」视图, 3 行) / true=仅已绑 (2) / false=仅未绑 (1)
        mockMvc.perform(get("/topo/instances/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(3));
        mockMvc.perform(get("/topo/instances/page").param("bound", "false")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").doesNotExist());
        // unclustered=true: 仅「已绑且无集群」→ 只有 p2
        mockMvc.perform(get("/topo/instances/page").param("bound", "true").param("unclustered", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].clusterIds").isEmpty());

        // processIds 批量反查 (通用服务清单「所属服务集」列回填): 已绑返回行, 未绑不返回
        // (反查必须显式 bound=true — 缺省现在是「全部」, 未绑行会混入回填)
        String resp = mockMvc.perform(get("/topo/instances/page")
                        .param("processIds", p1.getId(), p2.getId(), p3.getId())
                        .param("bound", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(resp).at("/data/total").asLong()).isEqualTo(2);
        assertThat(mapper.readTree(resp).at("/data/records").size()).isEqualTo(2);
    }

    @Test
    void batch_clusters_incremental_add_with_skips() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.4.1");
        account = createAccount("10.9.4.1", "appuser", AccountType.NORMAL);
        ProcessManaged p1 = createProcess("order-service", "/app/order");
        ProcessManaged p2 = createProcess("order-worker", "/app/order-2");
        String clusterA = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群A", "env", "PROD")));
        String clusterB = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群B")));
        String svc1 = dataId(postJson("/topo/services", java.util.Map.of("name", "order-service", "category", "APP")));
        postJson("/topo/instances/bind", java.util.Map.of("processIds", List.of(p1.getId()),
                "serviceId", svc1, "clusterIds", List.of(clusterA)));
        postJson("/topo/instances/bind", java.util.Map.of("processIds", List.of(p2.getId()),
                "serviceId", svc1, "clusterIds", List.of()));

        String pageResp = mockMvc.perform(get("/topo/instances/page").param("bound", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(pageResp).at("/data/total").asLong()).isEqualTo(2);

        // 混合批次: p1 (A 已存在 → 只加 B) / p2 (A、B 全新) / pGhost (未加入服务集 → skip)
        String body = postJson("/topo/instances/batch-clusters", java.util.Map.of(
                "processIds", List.of(p1.getId(), p2.getId(), "pGhost"),
                "clusterIds", List.of(clusterA, clusterB)));
        assertThat(mapper.readTree(body).at("/data/accepted").size()).isEqualTo(2);
        assertThat(mapper.readTree(body).at("/data/skipped").size()).isEqualTo(1);
        assertThat(mapper.readTree(body).at("/data/skipped/0/reason").asText()).contains("未加入服务集");

        // 增量语义: 重复提交同批 → 全部「均已存在」→ 快速失败 (VALIDATION_ERROR)
        mockMvc.perform(post("/topo/instances/batch-clusters").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of(
                                "processIds", List.of(p1.getId(), p2.getId()),
                                "clusterIds", List.of(clusterA, clusterB)))))
                .andExpect(jsonPath("$.code").value(10_001))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("全部被跳过")));

        // 两实例都已在 A+B → unclustered 视图为空
        mockMvc.perform(get("/topo/instances/page").param("bound", "true").param("unclustered", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));

        // SERVICE_OPERATOR 可用; 文件操作员被拒在权限层 (见 file_operator_forbidden_on_topology)
        mockMvc.perform(get("/topo/instances/page").param("bound", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[0].clusterNames.length()").value(2));
    }

    @Test
    void domain_crud_assignment_and_overview_slice() throws Exception {
        loginAsServiceOperator();
        String domainId = dataId(postJson("/topo/domains",
                java.util.Map.of("name", "老集群域", "description", "tomcat WAR")));
        // 重名 → 30_172 (合并后业务域码重排到 30_17x)
        mockMvc.perform(post("/topo/domains").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content("{\"name\":\"老集群域\"}"))
                .andExpect(jsonPath("$.code").value(30_172));

        String c1 = dataId(postJson("/topo/clusters",
                java.util.Map.of("name", "集群A", "domainId", domainId)));
        String c2 = dataId(postJson("/topo/clusters", java.util.Map.of("name", "集群B")));
        String sid = dataId(postJson("/topo/services",
                java.util.Map.of("name", "order-web", "category", "APP", "domainId", domainId)));

        // domainName 回填 (VO 批量补, 防 N+1)
        mockMvc.perform(get("/topo/clusters/page").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[?(@.name == '集群A')].domainName").value("老集群域"));

        // 非空域删不掉 → 30_173
        mockMvc.perform(delete("/topo/domains/" + domainId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_173));

        // overview 双向切片: 老域视图只含 c1; 全部域含 c1+c2
        mockMvc.perform(get("/topo/overview").param("domainId", domainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.clusters.length()").value(1))
                .andExpect(jsonPath("$.data.services.length()").value(1))
                .andExpect(jsonPath("$.data.domains.length()").value(1));
        mockMvc.perform(get("/topo/overview").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.clusters.length()").value(2));

        // 批量改归属: c2 也加到老域
        mockMvc.perform(put("/topo/domains/clusters/assign").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of("ids", java.util.List.of(c2), "domainId", domainId))))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/topo/overview").param("domainId", domainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.clusters.length()").value(2));

        // 清空归属 (domainId 省略 = 未归属): service 改回空
        mockMvc.perform(put("/topo/domains/services/assign").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of("ids", java.util.List.of(sid)))))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/topo/overview").param("domainId", "unassigned")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.services.length()").value(1));
    }

    @Test
    void file_operator_forbidden_on_topology() throws Exception {
        createUser("file-op", "Pass1234", List.of("FILE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("file-op", "Pass1234");
        mockMvc.perform(get("/topo/overview").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    @Test
    void uptime_order_on_instances_page() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.5.1");
        account = createAccount("10.9.5.1", "appuser", AccountType.NORMAL);
        // 三个进程: bbb(1h 前启动) / aaa(2h 前启动) / ccc(无身份 → startTime NULL)
        ProcessManaged pNew = createProcess("bbb-service", "/app/bbb");
        ProcessManaged pOld = createProcess("aaa-service", "/app/aaa");
        ProcessManaged pIdle = createProcess("ccc-service", "/app/ccc");
        java.time.Instant base = java.time.Instant.now();
        pNew.setProcessStartTime(base.minusSeconds(3600));
        processManagedMapper.updateById(pNew);
        pOld.setProcessStartTime(base.minusSeconds(7200));
        processManagedMapper.updateById(pOld);

        String svcId = dataId(postJson("/topo/services", java.util.Map.of("name", "order-service", "category", "APP")));
        postJson("/topo/instances/bind", java.util.Map.of(
                "processIds", List.of(pNew.getId(), pOld.getId(), pIdle.getId()),
                "serviceId", svcId, "clusterIds", List.of()));

        // asc = 刚启动在前 (时长升序 = startTime 降序), NULL 垫底: bbb → aaa → ccc
        String asc = mockMvc.perform(get("/topo/instances/page").param("uptimeOrder", "asc")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(asc)).containsExactly("bbb-service", "aaa-service", "ccc-service");

        // desc = 最久在前 (startTime 升序): aaa → bbb → ccc
        String desc = mockMvc.perform(get("/topo/instances/page").param("uptimeOrder", "desc")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(desc)).containsExactly("aaa-service", "bbb-service", "ccc-service");

        // 非法值忽略回退默认服务名序 (aaa → bbb → ccc, 走 <otherwise> 分支)
        String fallback = mockMvc.perform(get("/topo/instances/page").param("uptimeOrder", "hack")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(fallback)).containsExactly("aaa-service", "bbb-service", "ccc-service");
    }

    @Test
    void instances_page_keyword_username_and_label_filter() throws Exception {
        loginAsServiceOperator();
        host = createHost("10.9.6.1");
        account = createAccount("10.9.6.1", "redisop", AccountType.NORMAL);
        // 两进程均未绑定 (标签挂 processId 与绑定无关, 未绑行照常参与筛选)
        ProcessManaged p1 = createProcess("cache-a", "/app/cache-a");
        ProcessManaged p2 = createProcess("cache-b", "/app/cache-b");

        // keyword 命中启动账号 (口径同清单: 进程名/IP/账号/部署路径), 子串也命中
        mockMvc.perform(get("/topo/instances/page").param("keyword", "redisop")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(2));
        mockMvc.perform(get("/topo/instances/page").param("keyword", "disop")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(2));
        mockMvc.perform(get("/topo/instances/page").param("keyword", "nobody")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));

        // 标签: p1 挂 L1+L2, p2 挂 L1 (直插关系行 — 筛选只看 process_label_relation, 无 FK)
        labelRelationMapper.insert(rel(p1.getId(), "L1"));
        labelRelationMapper.insert(rel(p1.getId(), "L2"));
        labelRelationMapper.insert(rel(p2.getId(), "L1"));

        // ALL (缺省): 同时含全部所选标签 → 仅 p1
        String all = mockMvc.perform(get("/topo/instances/page").param("labelIds", "L1,L2")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(all)).containsExactly("cache-a");

        // ALL 显式 (大小写不敏感): 含 L1 → p1+p2
        String allExplicit = mockMvc.perform(get("/topo/instances/page")
                        .param("labelIds", "L1").param("labelMatch", "all")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(allExplicit)).containsExactly("cache-a", "cache-b");

        // ANY: 含任一所选标签 → p1+p2
        String any = mockMvc.perform(get("/topo/instances/page")
                        .param("labelIds", "L1,L2").param("labelMatch", "ANY")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(processNames(any)).containsExactly("cache-a", "cache-b");

        // 不存在的标签 → 宽容空页 (口径同清单, 不抛错)
        mockMvc.perform(get("/topo/instances/page").param("labelIds", "GHOST")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));

        // 非法 labelMatch → 400 (String fail-closed 手动解析, 不枚举直收)
        mockMvc.perform(get("/topo/instances/page")
                        .param("labelIds", "L1").param("labelMatch", "hack")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(10_001));
    }

    private ProcessLabelRelation rel(String processId, String labelId) {
        ProcessLabelRelation r = new ProcessLabelRelation();
        r.setProcessId(processId);
        r.setLabelId(labelId);
        return r;
    }

    private List<String> processNames(String pageBody) throws Exception {
        List<String> out = new java.util.ArrayList<>();
        for (JsonNode n : mapper.readTree(pageBody).at("/data/records")) {
            out.add(n.get("processName").asText());
        }
        return out;
    }
}
